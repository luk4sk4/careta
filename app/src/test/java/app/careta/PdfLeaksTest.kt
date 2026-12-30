package app.careta

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.careta.docs.*
import app.careta.docs.pdf.*
import app.careta.media.NotSafe
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Things people cover in a PDF that used to stay in the copy. Each file is made here, so what is hidden in it is plain to see. */
@RunWith(AndroidJUnit4::class)
class PdfLeaksTest {
    private fun work() = File.createTempFile("work", "").let { it.delete(); it.mkdirs(); it }
    @Before fun setUp() { PDFBoxResourceLoader.init(ApplicationProvider.getApplicationContext<Application>()); PagePictures.open = ::DesktopPictures }

    private fun pdf(draw: PDPageContentStream.(PDDocument, PDPage) -> Unit): File = File(work(), "in.pdf").also { f ->
        PDDocument().use { d -> val p = PDPage(PDRectangle(400f, 400f)).also(d::addPage); PDPageContentStream(d, p).use { it.draw(d, p) }; d.save(f) }
    }
    private fun scan(f: File) = PdfJob(f, work()).scan().findings.joinToString("\n") { "${it.title}: ${it.detail}" }
    private fun make(f: File) = PdfJob(f, work()).make(null, false)
    private fun PDPageContentStream.say(t: String, x: Float, y: Float, font: PDFont = PDType1Font.HELVETICA) { beginText(); setFont(font, 14f); newLineAtOffset(x, y); showText(t); endText() }
    private fun PDPageContentStream.box(x: Float, y: Float, w: Float, h: Float) { addRect(x, y, w, h); fill() }
    private fun embedded(d: PDDocument) = PDType0Font.load(d, ApplicationProvider.getApplicationContext<Application>().assets.open("com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf"), true)
    private fun <T> copy(f: File, look: (PDDocument) -> T): T = PDDocument.load(make(f).file).use(look)

    /** Everything written in the file, unpacked. */
    private fun raw(d: PDDocument): String = d.document.objects.joinToString("\n") { o -> val b = o.`object`; "$b" + ((b as? COSStream)?.let { s -> runCatching { s.createInputStream().use { it.readBytes() }.toString(Charsets.ISO_8859_1) }.getOrDefault("") } ?: "") }

    private fun link(d: PDDocument, p: PDPage, to: String, x: Float, y: Float, w: Float) { p.annotations = p.annotations + PDAnnotationLink().apply { rectangle = PDRectangle(x, y, w, 16f); action = PDActionURI().apply { uri = to } } }
    private fun links(d: PDDocument) = d.getPage(0).annotations.mapNotNull { ((it as? PDAnnotationLink)?.action as? PDActionURI)?.uri }

    @Test fun `the address under a black box goes with its link`() {
        val f = pdf { d, p ->
            say("Write to ana@empresa.es or see our web", 40f, 300f)
            box(95f, 296f, 112f, 18f)
            link(d, p, "mailto:ana@empresa.es", 96f, 297f, 108f); link(d, p, "https://example.org/web", 225f, 297f, 90f); link(d, p, "https://example.org/outside", 500f, 297f, 90f)
        }
        assertEquals(listOf("https://example.org/web"), copy(f, ::links))
    }

    // A photo that is red where the secret is and blue around it.
    private fun photo(d: PDDocument): PDImageXObject = LosslessFactory.createFromImage(d, Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE); for (y in 90 until 110) for (x in 100 until 200) setPixel(x, y, Color.RED) })
    /** How many red dots the pictures of the copy still hold. Read from the file itself: on Windows, a Bitmap made by the library has red and blue swapped. */
    private fun red(d: PDDocument): Int {
        var n = 0
        for (o in d.document.objects) (o.`object` as? COSStream)?.takeIf { it.getNameAsString(COSName.SUBTYPE) == "Image" }?.let { s ->
            if (s.getCOSName(COSName.COLORSPACE) == COSName.DEVICEGRAY) return@let // how see-through the photo is
            val b = s.createInputStream().use { it.readBytes() }
            assertEquals("three bytes for each dot", s.getInt(COSName.WIDTH) * s.getInt(COSName.HEIGHT) * 3, b.size)
            for (i in b.indices step 3) if (b[i].toInt() and 255 > 200 && b[i + 2].toInt() and 255 < 60) n++
        }
        return n
    }

    @Test fun `no line of dots stays under a black box, however large the photo is drawn`() {
        // From fewer dots than a screen to those of a good scan.
        val left = listOf(300f, 210f, 144f, 105f).associateWith { w ->
            val k = w / 300
            copy(pdf { d, _ -> drawImage(photo(d), 50f, 100f, w, 200 * k); box(50 + 100 * k - 8, 100 + 90 * k - 8, 100 * k + 16, 20 * k + 16) }, ::red)
        }
        assertEquals(left.mapValues { 0 }, left)
    }

    @Test fun `a photo crossed out with a thick pen loses what is under it`() {
        val pen = pdf { d, _ -> drawImage(photo(d), 50f, 100f, 300f, 200f); setLineWidth(26f); moveTo(140f, 200f); lineTo(260f, 200f); stroke() }
        assertTrue("Hidden parts of photos" in scan(pen)); assertEquals(0, copy(pen, ::red))
        // A thin line hides nothing, and a dashed one leaves gaps.
        val thin = pdf { d, _ -> drawImage(photo(d), 50f, 100f, 300f, 200f); setLineWidth(2f); moveTo(140f, 200f); lineTo(260f, 200f); stroke() }
        assertEquals(2000, copy(thin, ::red))
        val dashed = pdf { d, _ -> drawImage(photo(d), 50f, 100f, 300f, 200f); setLineWidth(26f); setLineDashPattern(floatArrayOf(20f, 20f), 0f); moveTo(140f, 200f); lineTo(260f, 200f); stroke() }
        assertTrue(copy(dashed, ::red) > 500)
    }

    private fun PDPageContentStream.blend(mode: String, alpha: Float) = setGraphicsStateParameters(com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState().apply { cosObject.setName("BM", mode); nonStrokingAlphaConstant = alpha })

    @Test fun `a black marker hides, and one that lets light through is told`() {
        val marker = pdf { d, _ -> drawImage(photo(d), 50f, 100f, 300f, 200f); blend("Multiply", 1f); box(140f, 185f, 120f, 30f) }
        assertEquals(0, copy(marker, ::red))
        val yellow = pdf { d, _ -> drawImage(photo(d), 50f, 100f, 300f, 200f); blend("Multiply", 1f); setNonStrokingColor(1f, 1f, 0f); box(140f, 185f, 120f, 30f) }
        assertEquals(2000, copy(yellow, ::red)); assertFalse("Badly covered" in scan(yellow))
        val almost = pdf { d, _ -> drawImage(photo(d), 50f, 100f, 300f, 200f); blend("Normal", .9f); box(140f, 185f, 120f, 30f) }
        assertTrue(scan(almost), "Badly covered picture" in scan(almost)); assertTrue(make(almost).remains.any { "under its cover" in it })
    }

    @Test fun `covered letters go even when the font does not say what they are`() {
        val f = pdf { d, _ ->
            val font = embedded(d); say("Balance", 40f, 300f, font); say("9.876.543", 120f, 300f, font); box(118f, 296f, 80f, 18f)
            say("Two words", 40f, 200f, font)
        }
        PDDocument.load(f).use { d -> for (o in d.document.objects) (o.`object` as? COSDictionary)?.removeItem(COSName.TO_UNICODE); d.save(File(f.parentFile, "mute.pdf")) }
        val mute = File(f.parentFile, "mute.pdf")
        assertTrue(scan(mute), "Covered text you can still copy" in scan(mute)); assertFalse("Invisible text" in scan(mute))
        // "Balance", "Two", "words" and the space between them.
        assertEquals(7 + 9, copy(mute) { d -> PageWalk(d.getPage(0), 0).run().glyphs.size })
    }

    @Test fun `text in a font the file lacks goes too when something light covers it`() {
        val f = pdf { d, _ ->
            say("Pay 4321 now", 40f, 300f)
            // A white picture with a see-through edge, as programs paste them.
            drawImage(LosslessFactory.createFromImage(d, Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE); setPixel(0, 0, Color.TRANSPARENT) }), 66f, 292f, 40f, 24f)
            say("Pen 8765 now", 40f, 200f)
            setStrokingColor(1f, 1f, 1f); setLineWidth(20f); moveTo(70f, 205f); lineTo(100f, 205f); stroke()
        }
        val words = copy(f) { d -> com.tom_roush.pdfbox.text.PDFTextStripper().getText(d) }
        assertFalse(words, "4321" in words); assertFalse(words, "8765" in words); assertTrue(words, "Pay" in words && "now" in words)
    }

    @Test fun `small pictures written inside the page and photos used as paint`() {
        val inside = pdf { _, _ ->
            appendRawCommands("q 40 0 0 40 100 100 cm BI /W 2 /H 2 /BPC 8 /CS /G ID abcd EI Q\n"); box(98f, 98f, 44f, 44f)
            appendRawCommands("q 40 0 0 40 200 100 cm BI /W 2 /H 2 /BPC 8 /CS /G ID wxyz EI Q\n"); say("Shown", 40f, 300f)
        }
        copy(inside) { d -> val r = raw(d); assertFalse("abcd" in r); assertTrue("wxyz" in r) }
        fun paint(covered: Float) = pdf { d, p ->
            val tile = d.document.createCOSStream().apply {
                setName(COSName.TYPE, "Pattern"); setInt("PatternType", 1); setInt("PaintType", 1); setInt("TilingType", 1); setInt("XStep", 300); setInt("YStep", 200)
                setItem(COSName.BBOX, PDRectangle(300f, 200f)); setItem(COSName.RESOURCES, PDResources().apply { put(COSName.getPDFName("P"), photo(d)) })
                createOutputStream().use { it.write("q 300 0 0 200 0 0 cm /P Do Q".toByteArray()) }
            }
            p.resources.cosObject.setItem(COSName.PATTERN, COSDictionary().apply { setItem("T", tile) })
            appendRawCommands("/Pattern cs /T scn 50 100 200 150 re f 0 g\n"); box(45f, 95f, covered, 160f); say("Shown", 40f, 300f)
        }
        assertEquals(0, copy(paint(210f), ::red))
        assertTrue(make(paint(120f)).remains.any { "under its cover" in it })
    }

    @Test fun `a bookmark with a short covered name goes`() {
        val f = File(work(), "marks.pdf")
        PDDocument().use { d ->
            val p = PDPage(PDRectangle(400f, 400f)).also(d::addPage)
            PDPageContentStream(d, p).use { it.say("Report on EVA GIL", 40f, 300f); it.box(105f, 296f, 70f, 18f); it.say("Part 1", 40f, 200f) }
            d.documentCatalog.documentOutline = PDDocumentOutline().apply { for (t in listOf("Eva Gil", "Summary: eva gil.", "Part 1", "Evaluation")) addLast(PDOutlineItem().apply { title = t; setDestination(p) }) }
            d.save(f)
        }
        assertEquals(listOf("Part 1", "Evaluation"), copy(f) { d -> d.documentCatalog.documentOutline.children().map { it.title } })
    }

    @Test(timeout = 60_000) fun `drawings inside drawings that would never end are refused`() {
        val f = pdf { d, p ->
            var inner = d.document.createCOSStream().apply { setName(COSName.SUBTYPE, "Form"); setItem(COSName.BBOX, PDRectangle(9f, 9f)); createOutputStream().use { it.write("0 0 1 1 re f".toByteArray()) } }
            repeat(18) { inner = d.document.createCOSStream().also { s -> s.setName(COSName.SUBTYPE, "Form"); s.setItem(COSName.BBOX, PDRectangle(9f, 9f)); val x = inner; s.setItem(COSName.RESOURCES, COSDictionary().apply { setItem(COSName.XOBJECT, COSDictionary().apply { setItem("X", x) }) }); s.createOutputStream().use { it.write("/X Do ".repeat(8).toByteArray()) } } }
            p.resources.cosObject.setItem(COSName.XOBJECT, COSDictionary().apply { setItem("X", inner) }); appendRawCommands("/X Do\n")
        }
        val e = runCatching { PdfJob(f, work()).scan() }.exceptionOrNull(); assertTrue("$e", e is NotSafe)
    }

}
