package com.droidconvert

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.droidconvert.core.RootAccessManager
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.Executors

/**
 * User-driven browser for paths that the device's superuser manager permits.
 * Files are exported only after the user chooses a destination.
 */
class RootFileBrowserActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val rootAccess = RootAccessManager()
    private lateinit var currentPathLabel: TextView
    private lateinit var status: TextView
    private lateinit var list: ListView
    private var entries: List<String> = emptyList()
    private var pendingSource: String? = null

    private val createDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val source = pendingSource
        pendingSource = null
        if (uri == null || source == null) {
            status.text = "Export cancelled."
            return@registerForActivityResult
        }
        exportFile(source, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 16, 18, 18)
        }
        layout.addView(TextView(this).apply {
            text = "Root File Browser"
            textSize = 23f
        })
        layout.addView(TextView(this).apply {
            text = "Browse only paths readable by an explicitly authorized superuser session. Select a file to export it through Android's document picker."
            textSize = 13f
            setPadding(0, 6, 0, 10)
        })
        val quickPaths = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "Android/data" to "/storage/emulated/0/Android/data",
            "Android/obb" to "/storage/emulated/0/Android/obb",
            "/data/app" to "/data/app"
        ).forEach { (label, path) ->
            quickPaths.addView(Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener { browse(path) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        layout.addView(quickPaths)
        val privatePaths = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        privatePaths.addView(Button(this).apply {
            text = "/data/user/0"
            isAllCaps = false
            setOnClickListener { confirmPrivatePath("/data/user/0") }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        privatePaths.addView(Button(this).apply {
            text = "/system"
            isAllCaps = false
            setOnClickListener { browse("/system") }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        privatePaths.addView(Button(this).apply {
            text = "/vendor"
            isAllCaps = false
            setOnClickListener { browse("/vendor") }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        layout.addView(privatePaths)
        layout.addView(Button(this).apply {
            text = "Up one directory"
            isAllCaps = false
            setOnClickListener {
                val parent = File(currentPathLabel.text.toString()).parent
                if (parent != null) browse(parent) else status.text = "Already at filesystem root."
            }
        })
        currentPathLabel = TextView(this).apply {
            textSize = 12f
            setPadding(0, 8, 0, 4)
        }
        layout.addView(currentPathLabel)
        status = TextView(this).apply {
            textSize = 12f
            setPadding(0, 4, 0, 8)
        }
        layout.addView(status)
        list = ListView(this)
        list.onItemClickListener = android.widget.AdapterView.OnItemClickListener { _, _, position, _ ->
            val selected = entries.getOrNull(position) ?: return@OnItemClickListener
            status.text = "Checking $selected…"
            worker.execute {
                val directory = runCatching { rootAccess.isDirectory(selected) }
                runOnUiThread {
                    directory.fold(
                        { isDirectory ->
                            if (isDirectory) browse(selected)
                            else {
                                pendingSource = selected
                                createDocument.launch(File(selected).name.ifBlank { "export.bin" })
                            }
                        },
                        { error -> status.text = "Cannot inspect selected path: ${error.message}" }
                    )
                }
            }
        }
        layout.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        layout.addView(Button(this).apply {
            text = "Close"
            isAllCaps = false
            setOnClickListener { finish() }
        })
        setContentView(layout)
        browse(intent.getStringExtra("path") ?: "/storage/emulated/0/Android/data")
    }

    private fun confirmPrivatePath(path: String) {
        AlertDialog.Builder(this)
            .setTitle("Private application data")
            .setMessage("This area can contain private app databases, account information, session tokens and other sensitive files. Continue only if you own or are authorized to inspect this device's data.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ -> browse(path) }
            .show()
    }

    private fun browse(path: String) {
        currentPathLabel.text = path
        status.text = "Requesting root access and listing directory…"
        worker.execute {
            val result = runCatching {
                val capability = rootAccess.inspect()
                if (!capability.available) throw SecurityException(capability.detail)
                rootAccess.listDirectory(path, maxEntries = 20_000)
                    .sortedBy { File(it).name.lowercase() }
            }
            runOnUiThread {
                result.fold(
                    { found ->
                        entries = found
                        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1,
                            found.map { File(it).name })
                        status.text = "${found.size} entries · root access verified"
                    },
                    { error ->
                        entries = emptyList()
                        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, emptyList<String>())
                        status.text = "Cannot read $path: ${error.message}"
                    }
                )
            }
        }
    }

    private fun exportFile(source: String, destinationUri: android.net.Uri) {
        status.text = "Reading protected file…"
        worker.execute {
            val result = runCatching {
                val temp = File(cacheDir, "root-export-${System.nanoTime()}.tmp")
                try {
                    val receipt = rootAccess.copyFileTo(source, temp)
                    val output = contentResolver.openOutputStream(destinationUri, "w")
                        ?: throw IllegalStateException("Android did not open the selected destination.")
                    output.use { target ->
                        FileInputStream(temp).use { input -> input.copyTo(target, 128 * 1024) }
                    }
                    temp.delete()
                    receipt
                } catch (error: Exception) {
                    temp.delete()
                    throw error
                }
            }
            runOnUiThread {
                result.fold(
                    { receipt ->
                        status.text = "Export complete · ${receipt.bytes} bytes · SHA-256 ${receipt.sha256}"
                    },
                    { error -> status.text = "Export failed: ${error.message}" }
                )
            }
        }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
