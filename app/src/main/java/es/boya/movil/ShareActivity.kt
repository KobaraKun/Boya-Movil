package es.boya.movil

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/** «Compartir → Boya» desde cualquier app: manda el texto o enlace al PC (se copia al portapapeles allí). */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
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
}
