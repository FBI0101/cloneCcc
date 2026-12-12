package com.verticaldl.app

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Biblioteca persistente dos downloads, exports e clipes locais. */
class LibraryActivity : AppCompatActivity() {
    private lateinit var listContainer: LinearLayout
    private lateinit var emptyView: TextView
    private lateinit var tabs: TabLayout
    private var currentCategory = VideoCategory.DOWNLOADED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)
        listContainer = findViewById(R.id.videoList)
        emptyView = findViewById(R.id.txtVazio)
        tabs = findViewById(R.id.videoTabs)
        findViewById<MaterialButton>(R.id.btnVoltar).setOnClickListener { finish() }
        VideoCategory.values().forEach { tabs.addTab(tabs.newTab().setText(it.label)) }
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                currentCategory = VideoCategory.values().getOrElse(tab.position) { VideoCategory.DOWNLOADED }
                carregarVideos()
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        carregarVideos()
    }

    override fun onResume() {
        super.onResume()
        if (::listContainer.isInitialized) carregarVideos()
    }

    private fun carregarVideos() {
        listContainer.removeAllViews()
        val videos = LocalVideoLibrary.list(applicationContext, currentCategory)
        emptyView.visibility = if (videos.isEmpty()) View.VISIBLE else View.GONE
        emptyView.text = when (currentCategory) {
            VideoCategory.DOWNLOADED -> "Ainda não há downloads salvos neste aparelho."
            VideoCategory.EXPORTED -> "Os vídeos exportados aparecerão aqui e também na galeria."
            VideoCategory.CLIPS -> "Ainda não há clipes salvos."
        }
        videos.forEach { video ->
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
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(12), dp(12))
            }
            val title = TextView(this).apply {
                text = video.title
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 15f
                maxLines = 2
            }
            val date = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(video.savedAt))
            val meta = TextView(this).apply {
                text = "${video.detail} · $date"
                setTextColor(0xFFAAAAAA.toInt())
                textSize = 12f
                setPadding(0, dp(4), 0, 0)
            }
            column.addView(title)
            column.addView(meta)
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(6), 0, 0)
            }
            actions.addView(MaterialButton(this).apply {
                text = "Assistir"
                setOnClickListener {
                    startActivity(Intent(this@LibraryActivity, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_FILE, video.file.absolutePath)
                        .putExtra(PlayerActivity.EXTRA_TITLE, video.title))
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            })
            actions.addView(MaterialButton(this).apply {
                text = "Editar"
                setOnClickListener {
                    startActivity(Intent(this@LibraryActivity, EditorActivity::class.java)
                        .putExtra(EditorActivity.EXTRA_FILE, video.file.absolutePath)
                        .putExtra(EditorActivity.EXTRA_TITLE, video.title))
                }
            })
            actions.addView(MaterialButton(this).apply {
                text = "Excluir"
                setOnClickListener { confirmarExclusao(video) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            })
            column.addView(actions)
            card.addView(column)
            listContainer.addView(card)
        }
    }

    private fun confirmarExclusao(video: LocalVideo) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Excluir vídeo")
            .setMessage("Excluir permanentemente ‘${video.title}’ do armazenamento privado do app? Esta ação não pode ser desfeita. Cópias já exportadas para a galeria não serão apagadas.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Excluir") { _, _ ->
                val roots = when (currentCategory) {
                    VideoCategory.DOWNLOADED -> listOf(
                        File(filesDir, "VerticalDL/downloads"),
                        File(cacheDir, "dl"),
                    )
                    VideoCategory.EXPORTED -> listOf(File(filesDir, "VerticalDL/exports"))
                    VideoCategory.CLIPS -> listOf(File(filesDir, "VerticalDL/clips"))
                }
                val candidate = runCatching { video.file.canonicalFile }.getOrNull()
                val isPrivateLibraryFile = candidate != null && roots.any { root ->
                    val canonicalRoot = runCatching { root.canonicalFile }.getOrNull()
                    canonicalRoot != null && candidate.path.startsWith(canonicalRoot.path + File.separator)
                }
                if (!isPrivateLibraryFile) {
                    Toast.makeText(this, "Este item não pode ser removido do armazenamento privado do app.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val deleted = runCatching { candidate!!.delete() }.getOrDefault(false)
                if (deleted) {
                    carregarVideos()
                    Toast.makeText(this, "Vídeo removido da biblioteca do app.", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Não foi possível excluir o arquivo.", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
