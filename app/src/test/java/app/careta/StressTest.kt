package app.careta

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.careta.docs.pdf.*
import app.careta.media.NotSafe
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Runs only when STRESS_PDFS names a folder: every PDF in it must be copied, or refused with a reason, and never crash. Writes a table. */
@RunWith(AndroidJUnit4::class)
class StressTest {
    @Test fun `any PDF`() {
        val dir = System.getenv("STRESS_PDFS"); assumeTrue(dir != null)
        PDFBoxResourceLoader.init(ApplicationProvider.getApplicationContext<Application>()); PagePictures.open = ::DesktopPictures
        val out = File(System.getenv("STRESS_OUT")!!).apply { mkdirs() }
        val pool = Executors.newFixedThreadPool(4)
        val jobs = File(dir!!).listFiles()!!.filter { it.extension in listOf("pdf", "docx", "xlsx", "pptx", "dotx", "docm", "xlsm") && !File(out, it.name + ".txt").exists() }.sortedBy { it.length() }.map { f -> f to pool.submit(Callable {
            val t = System.currentTimeMillis(); val work = File(out, "w-${f.name}").apply { mkdirs() }
            val r = try {
                val pdf = f.extension == "pdf"
                val s = if (pdf) PdfJob(f, work).scan() else app.careta.docs.office.OfficeJob(f, work).scan()
                val m = if (pdf) PdfJob(f, work).make(null, System.getenv("STRESS_NOTES") != null) else { app.careta.docs.office.OfficeJob(f, work).make(app.careta.docs.Author("Camille Laurent", true, null, null), true, "keep").file.copyTo(File(out, "keep-" + f.name), true); app.careta.docs.office.OfficeJob(f, work).make(null, false, "name") }
                m.file.copyTo(File(out, f.name), true); if (m.remains.isNotEmpty()) println("SAY ${f.name} ${m.remains}")
                "OK\t" + s.findings.filter { it.level == app.careta.docs.Level.CRITICAL }.joinToString("; ") { it.title + ": " + it.detail.replace("\n", " / ").take(160) }
            } catch (e: NotSafe) { val c = e.cause; "NO\t${e.message}\t${c ?: ""}\t${c?.stackTrace?.take(4)?.joinToString(" < ") { "${it.fileName}:${it.lineNumber}" } ?: ""}" } catch (e: Throwable) { "CRASH\t$e\t${e.stackTrace.take(5).joinToString(" < ")}" }
            if (System.getenv("STRESS_KEEP") == null) work.deleteRecursively()
            File(out, f.name + ".txt").writeText("$r\t${System.currentTimeMillis() - t}")
        }) }
        pool.shutdown()
        if (!pool.awaitTermination((System.getenv("STRESS_SECONDS") ?: "80").toLong(), TimeUnit.SECONDS)) pool.shutdownNow()
    }
}
