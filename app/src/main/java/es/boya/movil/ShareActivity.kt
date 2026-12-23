package es.boya.movil

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/** «Compartir → Boya» desde cualquier app: manda el texto o enlace al PC (se copia al portapapeles allí). */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
        val files = streams()
        if (files.isNotEmpty()) {
            if (!store.linked) Toast.makeText(this, "Primero vincula Boya Móvil con tu PC.", Toast.LENGTH_LONG).show()
            else {
                try {
                    UploadService.start(this, files)
                    Toast.makeText(this, if (files.size == 1) "Enviando el archivo al PC…" else "Enviando ${files.size} archivos al PC…", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) { Toast.makeText(this, "No se pudo empezar el envío.", Toast.LENGTH_LONG).show() }
            }
            finish()
            return
        }
        val body = intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().trim()
        val subject = intent?.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString().orEmpty().trim()
        val text = (if (subject.isNotEmpty() && subject != body && !body.contains(subject)) "$subject\n$body" else body).trim().take(4000)
        when {
            text.isEmpty() -> Toast.makeText(this, "No hay texto que enviar.", Toast.LENGTH_SHORT).show()
            !store.linked -> Toast.makeText(this, "Primero vincula Boya Móvil con tu PC.", Toast.LENGTH_LONG).show()
            else -> {
                Sender.enqueue(this, "share", text = text)
                Toast.makeText(this, "Enviando a Boya…", Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }

    /** Archivos que comparte otra app (uno o varios). */
    @Suppress("DEPRECATION")
    private fun streams(): List<Uri> {
        val i = intent ?: return emptyList()
        val out = ArrayList<Uri>()
        try {
            if (i.action == Intent.ACTION_SEND_MULTIPLE) {
                val l = if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                if (l != null) out.addAll(l)
            } else if (i.action == Intent.ACTION_SEND) {
                val u = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (u != null) out.add(u)
            }
        } catch (e: Exception) { }
        return out.filter { it.scheme == "content" }.take(20)
    }
}
