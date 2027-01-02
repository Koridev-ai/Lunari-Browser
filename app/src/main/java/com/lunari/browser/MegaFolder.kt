package com.lunari.browser

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast

object MegaFolder {

    fun confirm(activity: Activity, url: String, downloader: Downloader) {
        val link = MegaApi.parse(url) ?: return
        Toast.makeText(activity, "Leyendo la carpeta…", Toast.LENGTH_SHORT).show()
        Thread {
            var listing: MegaApi.Listing? = null
            var error = "No se pudo leer la carpeta"
            try {
                listing = MegaApi.list(link) { activity.isFinishing }
            } catch (e: MegaException) {
                error = e.message ?: error
            } catch (e: Exception) {
            }
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                val found = listing
                when {
                    found == null -> Toast.makeText(activity, error, Toast.LENGTH_LONG).show()
                    found.files.isEmpty() -> Toast.makeText(activity, "La carpeta está vacía", Toast.LENGTH_SHORT).show()
                    else -> show(activity, url, found, downloader)
                }
            }
        }.start()
    }

    private fun show(activity: Activity, url: String, listing: MegaApi.Listing, downloader: Downloader) {
        val size = Formatter.formatFileSize(activity, listing.files.sumOf { it.size })
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(listing.name)
            .setMessage("${listing.files.size} archivos · $size\nSe guardará en Descargas con sus subcarpetas.")
            .setPositiveButton("Descargar") { _, _ ->
                downloader.withStorage {
                    val intent = Intent(activity, MegaService::class.java).putExtra(MegaService.EXTRA_URL, url)
                    try {
                        activity.startForegroundService(intent)
                    } catch (e: Exception) {
                        Toast.makeText(activity, "No se pudo iniciar la descarga", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
