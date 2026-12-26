"""Makes the test PDFs. Every hidden thing is a word starting with SECRET, so tests can look for it."""
import io, os, subprocess, sys, tempfile
import pikepdf
from pikepdf import Name, Dictionary, Array, Stream, String
from PIL import Image, ImageDraw, ImageFont
from reportlab.lib.utils import ImageReader
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen import canvas

OUT = os.path.abspath(sys.argv[1]); os.makedirs(OUT, exist_ok=True)
TMP = tempfile.mkdtemp()
pdfmetrics.registerFont(TTFont("DV", "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"))
def out(n): return os.path.join(OUT, n)
def new(n, **k):
    c = canvas.Canvas(out(n), pagesize=(595, 842), **k)
    c.setAuthor("SECRETauthor Lucia Real"); c.setTitle("SECRETtitle"); c.setCreator("SECRETcreator"); return c

def photo(w=900, h=600, exif=True, mode="RGB", text=None):
    im = Image.new("RGB", (w, h), "#A9D3F2"); d = ImageDraw.Draw(im)
    for i, col in enumerate(["#F2654A", "#F7C02D", "#F5A3BE", "#1B7A4E"]): d.rectangle([i*w//4+20, h//4+i*30, (i+1)*w//4, h], fill=col)
    if text: d.text((w//2-160, h//2), text, fill="black", font=ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 40))
    im = im.convert(mode); b = io.BytesIO(); kw = {}
    if exif:
        e = Image.Exif(); e[0x010F] = "SECRETmake"; e[0x0110] = "SECRETmodel"; e[0x013B] = "SECRETphotographer"
        e.get_ifd(0x8825).update({1: "N", 2: (39.0, 27.0, 43.5), 3: "W", 4: (0.0, 22.0, 27.8)}); kw["exif"] = e; kw["comment"] = b"SECRETjpegcomment"
    im.save(b, "JPEG", quality=90, **kw); return b.getvalue()

# 1. plain: standard and embedded fonts, vector drawing, gradient, photo, link, bookmark
c = new("plain.pdf"); c.setFont("Helvetica", 14); c.drawString(60, 780, "Quarterly report, visible text"); c.setFont("DV", 12)
c.drawString(60, 750, "Texto con acentos: ñ á é í, and an € sign"); c.linkURL("https://example.org/page", (60, 700, 260, 716)); c.drawString(60, 703, "A link to a web page")
c.drawImage(ImageReader(io.BytesIO(photo())), 60, 400, 300, 200); c.linearGradient(60, 300, 360, 380, ("#F7C02D", "#2C5BD8")) if False else None
c.saveState(); p = c.beginPath(); p.rect(60, 300, 300, 80); c.clipPath(p, stroke=0); c.linearGradient(60, 300, 360, 380, ("yellow", "blue")); c.restoreState()
c.bookmarkPage("a"); c.addOutlineEntry("First chapter", "a"); c.showPage(); c.setFont("DV", 12); c.drawString(60, 780, "Second page"); c.bookmarkPage("b"); c.addOutlineEntry("Second chapter", "b"); c.save()

# 2. covered text, every way we know
c = new("covered.pdf"); c.setFont("DV", 14)
c.drawString(60, 780, "Salary of Ana is SECRETbox euros a year")
x = 60 + c.stringWidth("Salary of Ana is ", "DV", 14); w = c.stringWidth("SECRETbox", "DV", 14)
c.setFillColorRGB(0, 0, 0); c.rect(x-1, 776, w+2, 16, fill=1, stroke=0)
c.setFillColorRGB(1, 1, 1); c.drawString(60, 740, "SECRETwhite on white"); c.setFillColorRGB(0, 0, 0)
c.rect(60, 700, 200, 20, fill=1, stroke=0); c.drawString(64, 705, "SECRETblack on black")
c.setFillColorRGB(1, 1, 1); c.setFont("DV", 9); c.setFillColorRGB(0, 0, 0); c.setFont("DV", 14)
c.drawString(60, 660, "SECRETlabel"); c.rect(58, 655, 110, 18, fill=1, stroke=0); c.setFillColorRGB(1, 1, 1); c.setFont("DV", 9); c.drawString(70, 661, "[Name removed]"); c.setFillColorRGB(0, 0, 0); c.setFont("DV", 14)
c.saveState(); t = c.beginText(60, 620); t.setTextRenderMode(3); t.textLine("SECRETinvisible"); c.drawText(t); c.restoreState()
t = c.beginText(60, 600); t.setTextRenderMode(0); t.textLine("Visible after invisible"); c.drawText(t)
c.drawString(700, 560, "SECREToffpage")
c.saveState(); p = c.beginPath(); p.rect(60, 520, 5, 5); c.clipPath(p, stroke=0); c.drawString(200, 520, "SECRETclipped"); c.restoreState()
c.drawString(60, 480, "SECRETunderphoto"); c.drawImage(ImageReader(io.BytesIO(photo(exif=False))), 55, 440, 200, 60)
c.drawString(60, 400, "Highlighted but readable"); c.saveState(); c.setFillColorRGB(1, 1, 0); c.setFillAlpha(0.4); c.rect(58, 395, 190, 18, fill=1, stroke=0); c.restoreState()
c.drawString(60, 360, "Barely hidden HALFsecret here"); c.saveState(); c.setFillColorRGB(0, 0, 0); c.setFillAlpha(0.7); c.rect(58+c.stringWidth("Barely hidden ", "DV", 14), 355, 85, 18, fill=1, stroke=0); c.restoreState()
c.save()

# 3. page parts hidden: vector drawing under a box, photo part under a box, cropped photo
c = new("hidden_parts.pdf"); c.setFont("DV", 12); c.drawString(60, 800, "Photos with hidden parts")
im = photo(text="SECRET FACE"); c.drawImage(ImageReader(io.BytesIO(im)), 60, 500, 360, 240); c.setFillColorRGB(0, 0, 0); c.rect(150, 590, 200, 50, fill=1, stroke=0)
c.saveState(); p = c.beginPath(); p.rect(60, 250, 150, 100); c.clipPath(p, stroke=0); c.drawImage(ImageReader(io.BytesIO(photo(1000, 700, text="SECRET SIDE"))), 60, 200, 400, 280); c.restoreState()
png = Image.new("RGB", (300, 200), "#F7C02D"); ImageDraw.Draw(png).text((90, 90), "SECRET PNG", fill="black", font=ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 24))
c.drawImage(ImageReader(png), 300, 60, 240, 160); c.rect(360, 100, 130, 60, fill=1, stroke=0); c.save()

# 4. scan with a text layer, one word blacked out in the picture itself
im = Image.new("RGB", (1240, 1754), "white"); d = ImageDraw.Draw(im); f = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 40)
d.text((120, 150), "Scanned letter with readable words", fill="black", font=f); d.text((120, 250), "The code is SECRETscan thanks", fill="black", font=f)
x0 = 120 + d.textlength("The code is ", font=f); x1 = x0 + d.textlength("SECRETscan", font=f); d.rectangle([x0-4, 245, x1+4, 300], fill="black")
b = io.BytesIO(); im.save(b, "JPEG", quality=85); c = new("scan.pdf"); k = 595/1240
c.drawImage(ImageReader(io.BytesIO(b.getvalue())), 0, 842-1754*k, 595, 1754*k)
for y, s in ((150, "Scanned letter with readable words"), (250, "The code is SECRETscan thanks")):
    t = c.beginText(120*k, 842-(y+38)*k); t.setTextRenderMode(3); t.setFont("DV", 40*k); t.textLine(s); c.drawText(t)
c.save()

# 5. CMYK photo and colours
c = new("cmyk.pdf"); c.setFont("DV", 14); c.setFillColorCMYK(.8, .2, 0, .1); c.drawString(60, 780, "CMYK text"); c.rect(60, 700, 200, 40, fill=1)
c.drawImage(ImageReader(io.BytesIO(photo(mode="CMYK"))), 60, 420, 300, 200); c.save()

# 6. form with answers
c = new("form.pdf"); c.setFont("DV", 12); c.drawString(60, 780, "Name:"); a = c.acroForm
a.textfield(name="SECRETfieldname", tooltip="SECRETtooltip", x=120, y=770, width=200, height=24, value="Answer typed here", borderStyle="solid", fontName="Helvetica")
c.drawString(60, 730, "Agree:"); a.checkbox(name="agree", x=120, y=724, checked=True, buttonStyle="check"); c.save()

# 7. comments
c = new("comments.pdf"); c.setFont("DV", 14)
c.drawString(60, 780, "A highlighted sentence with a note"); c.drawString(60, 700, "Hidden by an annotation: SECRETannot"); c.save()
with pikepdf.open(out("comments.pdf"), allow_overwriting_input=True) as d:
    def ap(ops, bbox, **res): s = Stream(d, ops); s.update if False else None; s.Type = Name.XObject; s.Subtype = Name.Form; s.BBox = Array(bbox); s.Resources = Dictionary(**res); return d.make_indirect(s)
    def ann(**k): return d.make_indirect(Dictionary(Type=Name.Annot, T=String("SECRETcommenter"), M=String("D:20260102030405"), F=4, **k))
    r = [58, 775, 200, 795]
    hl = ann(Subtype=Name.Highlight, Rect=Array(r), QuadPoints=Array([58, 795, 200, 795, 58, 775, 200, 775]), C=Array([1, .9, 0]), Contents=String("Please check this number"),
             AP=Dictionary(N=ap(b"/G gs 1 .9 0 rg 58 775 142 20 re f", r, ExtGState=Dictionary(G=Dictionary(BM=Name.Multiply)))))
    note = ann(Subtype=Name.Text, Rect=Array([300, 775, 320, 795]), Contents=String("A sticky note"), Name=Name.Comment, AP=Dictionary(N=ap(b"1 .8 0 rg 300 775 20 20 re f", [300, 775, 320, 795])))
    r2 = [232, 695, 340, 715]; box = ann(Subtype=Name.Square, Rect=Array(r2), C=Array([0, 0, 0]), IC=Array([0, 0, 0]), AP=Dictionary(N=ap(b"0 g 232 695 108 20 re f", r2)))
    r3 = [60, 600, 200, 650]; ink = ann(Subtype=Name.Ink, Rect=Array(r3), InkList=Array([Array([60, 600, 200, 650])]), AP=Dictionary(N=ap(b"0 0 1 RG 3 w 62 602 m 100 660 150 590 198 648 c S", r3)))
    d.pages[0].Annots = Array([hl, note, box, ink]); d.save(out("comments.pdf"))

# 8. every hiding place outside the pages
c = new("traps.pdf"); c.setFont("DV", 14); c.drawString(60, 780, "Looks innocent"); c.save()
with pikepdf.open(out("traps.pdf"), allow_overwriting_input=True) as d:
    pg = d.pages[0]; root = d.Root
    d.attachments["SECRETattached.txt"] = b"SECRETattachment body"
    root.OpenAction = Dictionary(S=Name.JavaScript, JS=String("app.alert('SECRETscript')"))
    root.Metadata = d.make_stream(b"<?xpacket begin='' id='W5M0MpCehiHzreSzNTczkc9d'?><x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='http://www.w3.org/1999/02/22-rdf-syntax-ns#'><rdf:Description xmlns:dc='http://purl.org/dc/elements/1.1/'><dc:creator>SECRETxmp</dc:creator></rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end='w'?>", Type=Name.Metadata, Subtype=Name.XML)
    root.PieceInfo = Dictionary(App=Dictionary(LastModified=String("D:2026"), Private=String("SECRETpiece"))); root.Lang = String("SECRETlang")
    pg.Metadata = d.make_stream(b"SECRETpagemeta"); pg.PieceInfo = Dictionary(App=Dictionary(Private=String("SECRETpagepiece"))); pg.AA = Dictionary(O=Dictionary(S=Name.JavaScript, JS=String("SECRETpagescript")))
    pg.Thumb = d.make_stream(b"SECRETthumb", Width=1, Height=1)
    on, off = [d.make_indirect(Dictionary(Type=Name.OCG, Name=String(n))) for n in ("SECRETlayeron", "SECRETlayeroff")]
    root.OCProperties = Dictionary(OCGs=Array([on, off]), D=Dictionary(Order=Array([on, off]), OFF=Array([off])))
    pg.Resources.Properties = Dictionary(L1=on, L2=off); fn = list(pg.Resources.Font.keys())[-1]
    pg.Resources.XObject = Dictionary(SECRETunused=d.make_stream(b"SECRETunusedform", Type=Name.XObject, Subtype=Name.Form, BBox=Array([0, 0, 9, 9])))
    pg.contents_add(("% SECRETcodecomment\nq /OC /L1 BDC BT /Fx 12 Tf 60 700 Td (Shown layer) Tj ET EMC /OC /L2 BDC BT /Fx 12 Tf 60 680 Td (SECREThiddenlayer) Tj ET 60 600 50 50 re f EMC\n"
        "/P <</ActualText (SECRETactual) /Alt (SECRETalt)>> BDC BT /Fx 12 Tf 60 660 Td (Tagged words) Tj ET EMC Q").encode())
    pg.Resources.Font[Name.Fx] = Dictionary(Type=Name.Font, Subtype=Name.Type1, BaseFont=Name.Helvetica)
    root.StructTreeRoot = Dictionary(Type=Name.StructTreeRoot, K=Dictionary(S=Name.P, Alt=String("SECRETstructalt")))
    pg.Annots = Array([d.make_indirect(Dictionary(Type=Name.Annot, Subtype=Name.Link, Rect=Array([60, 775, 160, 795]), A=Dictionary(S=Name.URI, URI=String("file:///C:/Users/SECRETuser/doc.pdf"))))])
    d.make_indirect(Dictionary(Lost=String("SECRETorphan"))); d.save(out("traps.pdf"))
with open(out("traps.pdf"), "ab") as f: f.write(b"\n% SECRETtrailing\n")

# 9. text deleted in a later version, still in the file
c = new("revisions.pdf"); c.setFont("Helvetica", 14); c.drawString(60, 780, "SECREToldversion"); c.save()
raw = open(out("revisions.pdf"), "rb").read()
from pypdf import PdfReader, PdfWriter
from pypdf.generic import DecodedStreamObject, NameObject
w = PdfWriter(io.BytesIO(raw), incremental=True); s = DecodedStreamObject(); s.set_data(b"BT /F1 14 Tf 60 780 Td (New version) Tj ET"); w.pages[0][NameObject("/Contents")] = w._add_object(s); w.write(out("revisions.pdf"))

# 10. cropped page, rotated page
c = new("cropped.pdf"); c.setFont("DV", 14); c.drawString(60, 500, "Inside the crop"); c.drawString(60, 800, "SECREToutsidecrop"); c.showPage(); c.setFont("DV", 14); c.drawString(60, 500, "Turned page"); c.save()
with pikepdf.open(out("cropped.pdf"), allow_overwriting_input=True) as d: d.pages[0].CropBox = Array([0, 300, 595, 700]); d.pages[1].Rotate = 90; d.save(out("cropped.pdf"))

# 11. encrypted, restricted, damaged, not a PDF
with pikepdf.open(out("plain.pdf")) as d: d.save(out("password.pdf"), encryption=pikepdf.Encryption(user="u", owner="o"))
with pikepdf.open(out("plain.pdf")) as d: d.save(out("restricted.pdf"), encryption=pikepdf.Encryption(user="", owner="o"))
raw = open(out("plain.pdf"), "rb").read(); open(out("cut.pdf"), "wb").write(raw[:len(raw)//2]); open(out("fake.pdf"), "wb").write(b"%PDF-1.7\nnot really")

# 12. modern file structure
with pikepdf.open(out("covered.pdf")) as d: d.save(out("objectstreams.pdf"), object_stream_mode=pikepdf.ObjectStreamMode.generate, compress_streams=True)

# 13. from Chrome
html = os.path.join(TMP, "a.html"); open(os.path.join(TMP, "p.jpg"), "wb").write(photo())
open(html, "w").write("""<meta charset=utf8><title>SECRETpagetitle</title><style>@font-face{font-family:I;src:url(/usr/share/fonts/opentype/inter/Inter-Regular.otf)}body{font:16px I}.g{height:90px;background:linear-gradient(90deg,#f7c02d,#2c5bd8);border-radius:20px;box-shadow:0 8px 20px #0006}</style>
<h1>Printed from Chrome</h1><p>Ligatures: office, fluff. Accents: camión, señal. 日本語のテキスト. <a href="https://example.org/x">A link</a></p><div class=g></div><p style="opacity:.5">Half transparent paragraph</p><img src=p.jpg width=300>
<p>Code <span style="background:#000;color:#000">SECRETcss</span> after it</p><table border=1><tr><td>One<td>Two</table><p style="page-break-before:always">Page two</p>""")
js = os.path.join(TMP, "p.js"); open(js, "w").write(f"const {{chromium}}=require('playwright');(async()=>{{const b=await chromium.launch();const p=await b.newPage();await p.goto('file://{html}');await p.pdf({{path:'{out('chrome.pdf')}',format:'A4',printBackground:true,tagged:true,outline:true}});await b.close()}})()")
subprocess.run(["node", js], check=True)

# 14. from LibreOffice, with an OpenType font
from docx import Document
from docx.shared import Pt, Cm
d = Document(); d.core_properties.author = "SECRETdocauthor"; d.add_heading("Made in LibreOffice", 1); r = d.add_paragraph().add_run("Text in the Inter font, with señal."); r.font.name = "Inter"
d.add_paragraph("عربي Arabic and Ελληνικά Greek"); d.add_picture(io.BytesIO(photo()), width=Cm(8)); t = d.add_table(2, 2, "Table Grid"); t.cell(0, 0).text = "A"; t.cell(1, 1).text = "B"; d.add_page_break(); d.add_paragraph("Page two"); d.save(os.path.join(TMP, "libreoffice.docx"))
subprocess.run(["soffice", "--headless", f"-env:UserInstallation=file://{TMP}/lo", "--convert-to", "pdf", "--outdir", OUT, os.path.join(TMP, "libreoffice.docx")], check=True, capture_output=True)

# 15. signed
from pyhanko.sign import signers, fields
from pyhanko.pdf_utils.incremental_writer import IncrementalPdfFileWriter
from pyhanko.sign.signers import SimpleSigner
key, crt = os.path.join(TMP, "k.pem"), os.path.join(TMP, "c.pem")
subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", key, "-out", crt, "-days", "3650", "-subj", "/CN=SECRETsigner"], check=True, capture_output=True)
w = IncrementalPdfFileWriter(open(out("plain.pdf"), "rb")); fields.append_signature_field(w, fields.SigFieldSpec("Sig1", box=(300, 60, 500, 120)))
with open(out("signed.pdf"), "wb") as f: signers.PdfSigner(signers.PdfSignatureMetadata(field_name="Sig1", name="SECRETsigner"), signer=SimpleSigner.load(key, crt)).sign_pdf(w, output=f)
print(sorted(os.listdir(OUT)))
