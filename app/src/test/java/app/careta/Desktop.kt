package app.careta

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** The tests run Android's code on a computer. On Windows some of it trips over how files work there, which never happens on a phone. */
private val windows = File.separatorChar == '\\'

val PYTHON = if (windows) "python" else "python3"
val NOWHERE = File(if (windows) "NUL" else "/dev/null")

fun fileUri(f: File): Uri = Uri.Builder().scheme("file").path("/" + f.absoluteFile.invariantSeparatorsPath.trimStart('/')).build()

/** Lets the app share its files. FileProvider remembers the folders of the previous test, which are gone, and only understands paths with "/". */
fun freshSharing(context: Context) {
    @Suppress("UNCHECKED_CAST") val known = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as HashMap<String, Any>
    known.clear()
    if (!windows) return
    val type = Class.forName("androidx.core.content.FileProvider\$PathStrategy"); val dir = File(context.cacheDir, "share"); val name = "${context.packageName}.files"
    known[name] = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
        when (method.name) {
            "getUriForFile" -> { require((args[0] as File).startsWith(dir)); Uri.Builder().scheme("content").authority(name).path("photo/" + (args[0] as File).relativeTo(dir).invariantSeparatorsPath).build() }
            "getFileForUri" -> File(dir, (args[0] as Uri).path!!.removePrefix("/photo/"))
            else -> null
        }
    }
}

/** What the app last saved. Windows doesn't let a new file take the place of an old one by renaming it, so that step is done here. */
fun savedState(context: Context): File = File(context.filesDir, "careta.json").also { f ->
    val new = File(context.filesDir, "careta.json.new")
    if (windows && new.exists()) Files.move(new.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
}
