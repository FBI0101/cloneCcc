#!/usr/bin/env python3
"""Rank non-overlapping clip windows from whisper.cpp JSON, mirroring the app heuristic."""

import argparse
import json
import math
import re
import unicodedata
from pathlib import Path

EMPHASIS = {
    "absurdo", "atencao", "chocante", "crise", "erro", "inacreditavel", "importante",
    "incrivel", "medo", "melhor", "nunca", "perigo", "polemica", "problema", "segredo",
    "surpreendente", "verdade", "viral", "urgente", "cuidado",
}
PHRASES = [
    "nao acredito", "o que aconteceu", "a verdade", "presta atencao", "voce precisa",
    "ninguem te conta", "ninguem fala", "eu descobri", "olha isso", "por essa voce nao esperava",
]


def normalize(text: str) -> str:
    text = unicodedata.normalize("NFD", text.lower())
    text = "".join(char for char in text if unicodedata.category(char) != "Mn")
    return re.sub(r"[^a-z0-9?!=]+", " ", text).strip()


def extract_segments(payload: dict) -> list[dict]:
    raw = payload.get("transcription") or payload.get("segments") or []
    result = []
    for item in raw:
        offsets = item.get("offsets", {})
        start = offsets.get("from")
        end = offsets.get("to")
        if start is None or end is None:
            timestamps = item.get("timestamps", {})
            def parse_time(value: str) -> int:
                # Whisper JSON timestamps are HH:MM:SS,mmm.
                value = value.replace(",", ".")
                hh, mm, ss = value.split(":")
                return round((int(hh) * 3600 + int(mm) * 60 + float(ss)) * 1000)
            start = parse_time(timestamps.get("from", "00:00:00.000"))
            end = parse_time(timestamps.get("to", "00:00:00.000"))
        text = str(item.get("text", "")).strip()
        if text and int(end) > int(start):
            result.append({"start_ms": int(start), "end_ms": int(end), "text": text})
    return sorted(result, key=lambda item: item["start_ms"])


def suggest(duration_ms: int, requested_clip_ms: int, transcript: list[dict]) -> list[dict]:
    if duration_ms <= 0 or requested_clip_ms <= 0 or not transcript:
        return []

    clip_ms = min(duration_ms, requested_clip_ms)
    count = max(1, min(60, duration_ms // requested_clip_ms))
    max_start = max(0, duration_ms - clip_ms)
    step_ms = max(1000, min(5000, clip_ms // 8))
    starts = set(range(0, max_start + 1, step_ms))
    starts.add(max_start)
    for segment in transcript:
        start = segment["start_ms"]
        starts.update(max(0, min(max_start, start + delta)) for delta in (-1500, 0, 1500))

    candidates = []
    for start in starts:
        end = min(duration_ms, start + clip_ms)
        relevant = [s for s in transcript if s["end_ms"] > start and s["start_ms"] < end]
        text = " ".join(s["text"] for s in relevant).strip()
        if not text:
            continue
        overlap_ms = sum(max(0, min(end, s["end_ms"]) - max(start, s["start_ms"])) for s in relevant)
        overlap_ms = min(overlap_ms, end - start)
        normalized = normalize(text)
        words = [word for word in re.split(r"\s+", normalized) if word]
        keyword_count = sum(word in EMPHASIS for word in words)
        phrase_count = sum(phrase in normalized for phrase in PHRASES)
        question_count = text.count("?") + text.count("¿")
        exclamation_count = text.count("!") + text.count("¡")
        boundary_bonus = 0.35 if any(abs(s["start_ms"] - start) <= 1000 for s in relevant) else 0.0
        end_bonus = 0.20 if any(abs(s["end_ms"] - end) <= 1000 for s in relevant) else 0.0
        speech_ratio = overlap_ms / max(1, end - start)
        score = (speech_ratio * 2.3 + min(len(words), 120) * 0.035 + keyword_count * 0.75
                 + phrase_count + question_count * 0.7 + exclamation_count * 0.55
                 + boundary_bonus + end_bonus)
        candidates.append({
            "start_ms": start,
            "end_ms": end,
            "score": round(score, 3),
            "excerpt": re.sub(r"\s+", " ", text)[:160],
        })

    selected = []
    for candidate in sorted(candidates, key=lambda item: item["score"], reverse=True):
        if len(selected) >= count:
            break
        if not any(item["start_ms"] < candidate["end_ms"] and candidate["start_ms"] < item["end_ms"] for item in selected):
            selected.append(candidate)

    fallback_count = min(60, math.ceil(duration_ms / requested_clip_ms))
    index = 0
    while len(selected) < min(count, fallback_count):
        start = min(max_start, index * requested_clip_ms)
        end = min(duration_ms, start + clip_ms)
        if not any(item["start_ms"] < end and start < item["end_ms"] for item in selected):
            selected.append({
                "start_ms": start,
                "end_ms": end,
                "score": 0.0,
                "excerpt": "Trecho selecionado por duração como alternativa",
            })
        index += 1
        if index > 62:
            break
    return sorted(selected, key=lambda item: item["start_ms"])


def stamp(ms: int) -> str:
    seconds = max(0, ms // 1000)
    return f"{seconds // 3600:02d}:{(seconds % 3600) // 60:02d}:{seconds % 60:02d}"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--transcription", required=True)
    parser.add_argument("--duration-seconds", required=True, type=float)
    parser.add_argument("--clip-seconds", required=True, type=int)
    parser.add_argument("--output", required=True)
    parser.add_argument("--report", required=True)
    args = parser.parse_args()

    payload = json.loads(Path(args.transcription).read_text(encoding="utf-8"))
    segments = extract_segments(payload)
    duration_ms = round(args.duration_seconds * 1000)
    clips = suggest(duration_ms, args.clip_seconds * 1000, segments)
    result = {
        "engine": "whisper.cpp CPU, ggml-base, language=pt",
        "selection": "heurística de fala/fronteiras/frases/palavras; não é análise semântica de polêmica",
        "duration_ms": duration_ms,
        "clip_duration_seconds": args.clip_seconds,
        "transcript_segments": segments,
        "suggested_cuts": clips,
    }
    Path(args.output).write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    lines = [
        "# Resultado do teste Whisper no GitHub Actions",
        "",
        f"- Duração processada: {duration_ms / 1000:.1f} s",
        f"- Segmentos transcritos: {len(segments)}",
        f"- Cortes sugeridos: {len(clips)} × {args.clip_seconds} s",
        "- Modelo: whisper.cpp `base`, CPU, idioma `pt`.",
        "- Seleção: heurística explicável; não entende semântica nem identifica polêmica com confiabilidade.",
        "",
        "## Trechos sugeridos",
        "",
    ]
    for index, clip in enumerate(clips, 1):
        lines.append(f"{index}. **{stamp(clip['start_ms'])}–{stamp(clip['end_ms'])}** (score {clip['score']})")
        lines.append(f"   {clip['excerpt']}")
    if not clips:
        lines.append("Nenhum corte foi sugerido: a transcrição não retornou segmentos válidos.")
    Path(args.report).write_text("\n".join(lines) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
