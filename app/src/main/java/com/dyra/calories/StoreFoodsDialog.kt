package com.dyra.calories

import android.app.Activity
import android.view.LayoutInflater
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import java.util.Locale

/** Окна управления базой магазинных товаров: скачать, обновить, удалить. */
object StoreFoodsDialog {

    private fun megabytes(bytes: Long): String =
        String.format(Locale("ru"), "%.1f", bytes / 1024.0 / 1024.0)

    fun show(activity: Activity) {
        val info = StoreFoods.installedInfo(activity)
        if (info == null) {
            offerDownload(activity)
            return
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.store_db_title)
            .setMessage(
                activity.getString(R.string.store_db_installed, info.count, info.built) +
                    "\n\n" + activity.getString(R.string.store_db_attribution)
            )
            .setPositiveButton(R.string.store_db_update) { _, _ -> offerDownload(activity) }
            .setNeutralButton(R.string.delete) { _, _ ->
                StoreFoods.delete(activity)
                Toast.makeText(activity, R.string.store_db_deleted, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /** Узнать размер свежей базы и предложить скачать. */
    private fun offerDownload(activity: Activity) {
        val progress = showProgressDialog(activity, R.string.store_db_checking)
        StoreFoods.fetchRemoteInfo { remote ->
            if (activity.isFinishing || !progress.isShowing) return@fetchRemoteInfo
            progress.dismiss()
            if (remote == null) {
                Toast.makeText(activity, R.string.store_db_unavailable, Toast.LENGTH_LONG).show()
                return@fetchRemoteInfo
            }
            AlertDialog.Builder(activity)
                .setTitle(R.string.store_db_title)
                .setMessage(
                    activity.getString(
                        R.string.store_db_offer,
                        remote.count,
                        megabytes(remote.sizeBytes),
                        remote.built
                    ) + "\n\n" + activity.getString(R.string.store_db_attribution)
                )
                .setPositiveButton(R.string.store_db_download) { _, _ -> startDownload(activity) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun startDownload(activity: Activity) {
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_download, null)
        val bar = view.findViewById<ProgressBar>(R.id.downloadProgress)
        val text = view.findViewById<TextView>(R.id.downloadText)
        text.text = activity.getString(R.string.store_db_downloading, 0)

        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.store_db_title)
            .setView(view)
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel) { _, _ -> StoreFoods.cancelDownload() }
            .show()

        StoreFoods.download(
            activity,
            onProgress = { percent ->
                bar.progress = percent
                text.text = activity.getString(R.string.store_db_downloading, percent)
            },
            onDone = { ok ->
                if (dialog.isShowing) dialog.dismiss()
                if (activity.isFinishing) return@download
                Toast.makeText(
                    activity,
                    if (ok) R.string.store_db_ready else R.string.store_db_failed,
                    Toast.LENGTH_LONG
                ).show()
            }
        )
    }
}
