package com.verticaldl.app

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

/** Biblioteca local de clipes baixados, disponíveis para reabrir no editor. */
class LibraryActivity : AppCompatActivity() {
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)
        listContainer = findViewById(R.id.clipList)
        findViewById<MaterialButton>(R.id.btnVoltar).setOnClickListener { finish() }
        carregarClipes()
    }

    override fun onResume() {
        super.onResume()
        if (::listContainer.isInitialized) carregarClipes()
    }

    private fun carregarClipes() {
        listContainer.removeAllViews()
        val clips = ClipLibrary.list(applicationContext)
        findViewById<TextView>(R.id.txtVazio).visibility = if (clips.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        clips.forEach { clip ->
            val card = MaterialCardView(this).apply {
                radius = dp(14).toFloat()
                cardElevation = dp(1).toFloat()
                setCardBackgroundColor(0xFF17171D.toInt())
                strokeWidth = dp(1)
                strokeColor = 0xFF2D2D37.toInt()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(12) }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(12), dp(12))
            }
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val name = TextView(this).apply {
                text = "${clip.title} · clipe ${clip.part}"
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 15f
                maxLines = 2
            }
            val meta = TextView(this).apply {
                // A data/hora é obtida sem depender de metadados externos.
                text = "${clip.file.length() / 1024 / 1024} MB · salvo em ${java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(clip.savedAt))}"
                setTextColor(0xFFAAAAAA.toInt())
                textSize = 12f
                setPadding(0, dp(4), 0, 0)
            }
            details.addView(name)
            details.addView(meta)
            row.addView(details)
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(6), 0, 0)
            }
            actions.addView(MaterialButton(this).apply {
                text = "Assistir"
                setOnClickListener {
                    startActivity(Intent(this@LibraryActivity, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_FILE, clip.file.absolutePath)
                        .putExtra(PlayerActivity.EXTRA_TITLE, "${clip.title} · clipe ${clip.part}"))
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            })
            actions.addView(MaterialButton(this).apply {
                text = "Editar"
                setOnClickListener {
                    startActivity(Intent(this@LibraryActivity, EditorActivity::class.java)
                        .putExtra(EditorActivity.EXTRA_FILE, clip.file.absolutePath)
                        .putExtra(EditorActivity.EXTRA_TITLE, "${clip.title} · clipe ${clip.part}"))
                }
            })
            row.addView(actions)
            card.addView(row)
            listContainer.addView(card)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
