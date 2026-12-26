"""Makes Word, Excel and PowerPoint files full of traps. Everything that must not survive starts with SECRET.
Usage: python3 tools/make_office_samples.py app/src/test/resources/docs"""
import io, re, sys, zipfile, datetime
from docx import Document
from docx.shared import Cm, RGBColor
from docx.enum.style import WD_STYLE_TYPE
import openpyxl
from openpyxl.comments import Comment
from openpyxl.chart import BarChart, Reference
from openpyxl.workbook.defined_name import DefinedName
from pptx import Presentation
from pptx.util import Inches, Emu
from pptx.chart.data import CategoryChartData
from pptx.enum.chart import XL_CHART_TYPE
from PIL import Image, ImageDraw, PngImagePlugin

OUT = sys.argv[1] + "/"

def photo(kind="JPEG", mark=None):
    i = Image.new("RGB", (400, 200), (170, 210, 240)); d = ImageDraw.Draw(i)
    for k, c in enumerate([(240, 100, 75), (245, 190, 45), (245, 165, 190), (30, 125, 80)]): d.rectangle([k * 100 + 8, 60 + k * 8, k * 100 + 92, 200], fill=c)
    b = io.BytesIO()
    if kind == "JPEG":
        e = Image.Exif(); e[271] = "SECRETcam"; e[272] = "Pixel"; e[315] = mark or "SECRETartist"; g = e.get_ifd(0x8825); g[1] = "N"; g[2] = (40.0, 24.0, 59.0); g[3] = "W"; g[4] = (3.0, 42.0, 9.0)
        i.save(b, "JPEG", quality=92, exif=e)
    else:
        p = PngImagePlugin.PngInfo(); p.add_text("Author", mark or "SECRETpng"); i.save(b, "PNG", pnginfo=p)
    b.seek(0); return b

def change(name, edit):
    """Opens a finished file as a ZIP so edit(parts) can put in what the libraries can't."""
    z = zipfile.ZipFile(OUT + name); parts = {n: z.read(n) for n in z.namelist()}; z.close(); edit(parts)
    with zipfile.ZipFile(OUT + name, "w", zipfile.ZIP_DEFLATED) as o:
        for n, b in parts.items(): o.writestr(n, b)

def sub(parts, n, a, b, count=1):
    t = parts[n].decode(); assert a in t, (n, a); parts[n] = t.replace(a, b, count).encode()
def part(parts, n, kind, body):
    parts[n] = body.encode(); sub(parts, "[Content_Types].xml", "</Types>", f'<Override PartName="/{n}" ContentType="{kind}"/></Types>')
def link(parts, rels, id, kind, target, more=""):
    if rels not in parts: parts[rels] = b'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"></Relationships>'
    kind = kind if "://" in kind else "http://schemas.openxmlformats.org/officeDocument/2006/relationships/" + kind
    sub(parts, rels, "</Relationships>", f'<Relationship Id="{id}" Type="{kind}" Target="{target}"{more}/></Relationships>')

def props(p):
    p.author = "SECRETauthor Lopez"; p.last_modified_by = "SECRETeditor"; p.title = "SECRETtitle"; p.keywords = "SECRETkeyword"; p.comments = "SECRETdescription"
    p.created = datetime.datetime(2026, 3, 4, 9, 15); p.modified = datetime.datetime(2026, 5, 6, 17, 40)

def company(parts):
    parts["docProps/app.xml"] = b'<?xml version="1.0" encoding="UTF-8"?><Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"><Template>SECRETtemplate.dotm</Template><TotalTime>214</TotalTime><Application>Microsoft Office Word</Application><Company>SECRETcompany SL</Company><Manager>SECRETmanager</Manager><AppVersion>16.0000</AppVersion></Properties>'
    if b"docProps/app.xml" not in parts["[Content_Types].xml"]: sub(parts, "[Content_Types].xml", "</Types>", '<Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/></Types>')
    part(parts, "docProps/custom.xml", "application/vnd.openxmlformats-officedocument.custom-properties+xml", '<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/custom-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes"><property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="2" name="Client"><vt:lpwstr>SECRETclient</vt:lpwstr></property></Properties>')
    link(parts, "_rels/.rels", "rIdC", "custom-properties", "docProps/custom.xml")
    part(parts, "customXml/item1.xml", "application/xml", '<x xmlns="urn:corp">SECRETcustomxml</x>')
    parts["docProps/thumbnail.jpeg"] = photo().read(); link(parts, "_rels/.rels", "rIdT", "http://schemas.openxmlformats.org/package/2006/relationships/metadata/thumbnail", "docProps/thumbnail.jpeg")
    if b'Extension="jpeg"' not in parts["[Content_Types].xml"]: sub(parts, "[Content_Types].xml", "<Default", '<Default Extension="jpeg" ContentType="image/jpeg"/><Default')

W = 'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"'

def word(name, traps):
    d = Document(); props(d.core_properties)
    d.add_heading("Quarterly report", 1); d.add_paragraph("Visible text with accents: ñ á é í, and an € sign.")
    d.add_paragraph("MARK1"); d.add_paragraph("MARK2"); d.add_paragraph("MARK3"); d.add_paragraph("MARK4")
    s = d.styles.add_style("Quiet", WD_STYLE_TYPE.CHARACTER); s.font.hidden = True
    p = d.add_paragraph("Before "); p.add_run("SECREThidden").font.hidden = True; p.add_run("after. "); p.add_run("SECRETbystyle", style="Quiet"); p.add_run("End.")
    d.add_picture(photo(), width=Cm(8)); d.add_picture(photo("PNG"), width=Cm(8))
    t = d.add_table(2, 2); t.cell(0, 0).text = "Cell A"; t.cell(1, 1).text = "Cell D"; t.cell(1, 0).text = "MARKROW"
    d.sections[0].header.paragraphs[0].text = "MARKHEAD"; d.sections[0].footer.paragraphs[0].text = "Page footer"
    d.add_paragraph("Last line."); d.save(OUT + name)
    def edit(parts):
        company(parts); m = "word/document.xml"; R = "word/_rels/document.xml.rels"
        def para(mark, xml): parts[m] = re.sub(rf"<w:p(?: [^>]*)?>(?:(?!</w:p>).)*{mark}(?:(?!</w:p>).)*</w:p>".encode(), lambda _: xml.encode(), parts[m], count=1, flags=re.S)
        who = 'w:id="{}" w:author="SECRETreviewer" w:date="2026-04-05T10:11:12Z"'
        if traps:
            para("MARK1", f'<w:p w:rsidR="00AB12CD"><w:r><w:t xml:space="preserve">Kept </w:t></w:r><w:ins {who.format(90)}><w:r><w:t xml:space="preserve">added </w:t></w:r></w:ins><w:del {who.format(91)}><w:r><w:delText>SECRETdeleted</w:delText></w:r></w:del><w:r><w:rPr><w:b/><w:rPrChange {who.format(92)}><w:rPr/></w:rPrChange></w:rPr><w:t>words</w:t></w:r></w:p>'
                 f'<w:p><w:pPr><w:rPr><w:del {who.format(93)}/></w:rPr></w:pPr><w:r><w:t xml:space="preserve">First half </w:t></w:r></w:p><w:p><w:r><w:t>second half</w:t></w:r></w:p>')
            para("MARK2", '<w:p><w:commentRangeStart w:id="0"/><w:r><w:t>Commented words</w:t></w:r><w:commentRangeEnd w:id="0"/><w:r><w:commentReference w:id="0"/></w:r></w:p>')
            part(parts, "word/comments.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml", f'<w:comments {W}><w:comment w:id="0" w:author="SECRETreviewer" w:initials="SR" w:date="2026-04-05T10:11:12Z"><w:p><w:r><w:t>COMMENTtext to check</w:t></w:r></w:p></w:comment></w:comments>'); link(parts, R, "rIdK", "comments", "comments.xml")
            part(parts, "word/people.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.people+xml", '<w15:people xmlns:w15="http://schemas.microsoft.com/office/word/2012/wordml"><w15:person w15:author="SECRETreviewer"><w15:presenceInfo w15:providerId="AD" w15:userId="S::SECRETmail@corp.example::1b2c"/></w15:person></w15:people>'); link(parts, R, "rIdP", "http://schemas.microsoft.com/office/2011/relationships/people", "people.xml")
            para("MARKROW", '<w:p><w:r><w:t>Cell C</w:t></w:r></w:p>')
            sub(parts, m, "</w:tbl>", f'<w:tr><w:trPr><w:del {who.format(94)}/></w:trPr><w:tc><w:p><w:del {who.format(95)}><w:r><w:delText>SECRETrow</w:delText></w:r></w:del></w:p></w:tc><w:tc><w:p/></w:tc></w:tr></w:tbl>')
        else:
            para("MARK1", '<w:p><w:r><w:t>Plain words</w:t></w:r></w:p>'); para("MARK2", '<w:p><w:r><w:t>More plain words</w:t></w:r></w:p>'); para("MARKROW", '<w:p><w:r><w:t>Cell C</w:t></w:r></w:p>')
        def field(code, shown): return f'<w:r><w:fldChar w:fldCharType="begin"/></w:r><w:r><w:instrText xml:space="preserve"> {code} </w:instrText></w:r><w:r><w:fldChar w:fldCharType="separate"/></w:r><w:r><w:t>{shown}</w:t></w:r><w:r><w:fldChar w:fldCharType="end"/></w:r>'
        para("MARK3", '<w:p><w:r><w:t xml:space="preserve">Written by </w:t></w:r>' + field("AUTHOR \\* MERGEFORMAT", "SECRETauthor Lopez") + '<w:r><w:t xml:space="preserve"> in </w:t></w:r><w:fldSimple w:instr=" FILENAME \\p "><w:r><w:t>C:\\Users\\SECRETuser\\report.docx</w:t></w:r></w:fldSimple><w:r><w:t xml:space="preserve"> page </w:t></w:r>' + field("PAGE", "1") + '</w:p>')
        para("MARK4", '<w:p><w:hyperlink r:id="rIdW" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><w:r><w:t>A web link</w:t></w:r></w:hyperlink><w:r><w:t xml:space="preserve"> and </w:t></w:r><w:hyperlink r:id="rIdF" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><w:r><w:t>a file link</w:t></w:r></w:hyperlink></w:p>')
        link(parts, R, "rIdW", "hyperlink", "https://example.org/", ' TargetMode="External"'); link(parts, R, "rIdF", "hyperlink", "file:///C:/Users/SECRETuser/plan.xlsx", ' TargetMode="External"')
        link(parts, R, "rIdX", "customXml", "../customXml/item1.xml")
        for h in [n for n in parts if n.startswith("word/header")]:
            if b"MARKHEAD" in parts[h]: sub(parts, h, "MARKHEAD", "Report header")
        t = parts[m].decode(); ids = re.findall(r"<wp:docPr [^>]*>", t); t = t.replace(ids[0], ids[0].replace("/>", ' descr="C:\\Users\\SECRETuser\\Pictures\\IMG_1.jpg"/>') if ids[0].endswith("/>") else ids[0][:-1] + ' descr="C:\\Users\\SECRETuser\\Pictures\\IMG_1.jpg">')
        t = t.replace("<a:stretch>", '<a:srcRect l="25000" r="25000"/><a:stretch>', 1); parts[m] = t.encode()
        parts["word/settings.xml"] = re.sub(rb"(<w:settings[^>]*>)", rb'\1<w:attachedTemplate r:id="rIdA" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"/>', parts["word/settings.xml"], count=1)
        link(parts, "word/_rels/settings.xml.rels", "rIdA", "attachedTemplate", "file:///C:/Users/SECRETuser/SECRETtemplate.dotm", ' TargetMode="External"')
        sub(parts, "word/settings.xml", "</w:settings>", '<w:rsids><w:rsidRoot w:val="00AB12CD"/><w:rsid w:val="00AB12CD"/></w:rsids><w:docVars><w:docVar w:name="x" w:val="SECRETdocvar"/></w:docVars></w:settings>')
    change(name, edit)

def excel():
    b = openpyxl.Workbook(); props(b.properties); b.properties.creator = "SECRETauthor Lopez"; b.properties.lastModifiedBy = "SECRETeditor"; s = b.active; s.title = "Sales"
    for r in [["Month", "Units", "Price", "Total"], ["January", 10, 2.5, "=B2*C2"], ["February", 20, 2.5, "=B3*C3"], ["SECRETrowtext", 7777, 1, "=B4*C4"], ["March", 30, 3, "=B5*C5+Hidden!A2"]]: s.append(r)
    s["F1"] = "SECRETcolumn"; s["F2"] = 8888; s.column_dimensions["F"].hidden = True; s.row_dimensions[4].hidden = True
    s["A2"].comment = Comment("SECRETreviewer:\nCOMMENTtext to check", "SECRETreviewer"); s["H1"] = "Accents ñ € 日本"
    h = b.create_sheet("Hidden"); h["A1"] = "SECRETsheet"; h["A2"] = 5; h.sheet_state = "hidden"
    n = b.create_sheet("Notes"); n["A1"] = "Second sheet"; n["A2"] = "=Sales!D2+1"
    c = BarChart(); c.title = "Units"; c.add_data(Reference(s, min_col=2, min_row=1, max_row=3), titles_from_data=True); c.set_categories(Reference(s, min_col=1, min_row=2, max_row=3)); n.add_chart(c, "C3")
    from openpyxl.drawing.image import Image as I
    n.add_image(I(photo()), "C20"); b.defined_names["Secretname"] = DefinedName("Secretname", attr_text="Hidden!$A$1"); b.save(OUT + "excel.xlsx")
    def edit(parts):
        company(parts)
        # Formulas with their results, as Excel saves them.
        for sheet, vals in (("xl/worksheets/sheet1.xml", {"D2": 25, "D3": 50, "D4": 7777, "D5": 95}), ("xl/worksheets/sheet3.xml", {"A2": 26})):
            t = parts[sheet].decode()
            for ref, v in vals.items(): t = re.sub(rf'(<c r="{ref}"[^>]*>(?:<f>[^<]*</f>))<v\s*/>|(<c r="{ref}"[^>]*>(?:<f>[^<]*</f>))<v></v>', lambda m: (m.group(1) or m.group(2)) + f"<v>{v}</v>", t)
            parts[sheet] = t.encode()
        # Words in one shared list, as Excel keeps them, with one no cell uses any more.
        words = ["SECRETleftover"]
        for n in [n for n in parts if n.startswith("xl/worksheets/sheet")]:
            def move(m): words.append(m.group(2)); return f'<c {m.group(1)}t="s"><v>{len(words) - 1}</v></c>'
            parts[n] = re.sub(r'<c ([^>]*)t="inlineStr"><is>(.*?)</is></c>', move, parts[n].decode()).encode()
        part(parts, "xl/sharedStrings.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml", '<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">' + "".join(f"<si>{w}</si>" if w.startswith("<") else f"<si><t>{w}</t></si>" for w in words) + "</sst>"); link(parts, "xl/_rels/workbook.xml.rels", "rIdS", "sharedStrings", "sharedStrings.xml")
        part(parts, "xl/externalLinks/externalLink1.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.externalLink+xml", '<externalLink xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><externalBook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" r:id="rId1"><sheetNames><sheetName val="S"/></sheetNames><sheetDataSet><sheetData sheetId="0"><row r="1"><cell r="A1" t="str"><v>SECRETexternal</v></cell></row></sheetData></sheetDataSet></externalBook></externalLink>')
        link(parts, "xl/externalLinks/_rels/externalLink1.xml.rels", "rId1", "externalLinkPath", "file:///C:/Users/SECRETuser/budget.xlsx", ' TargetMode="External"'); link(parts, "xl/_rels/workbook.xml.rels", "rIdE", "externalLink", "externalLinks/externalLink1.xml")
        t = parts["xl/workbook.xml"].decode(); t = t.replace("</sheets>", '</sheets><externalReferences><externalReference r:id="rIdE" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"/></externalReferences>', 1); parts["xl/workbook.xml"] = t.encode()
        part(parts, "xl/connections.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.connections+xml", '<connections xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><connection id="1" name="c" type="1" refreshedVersion="6"><dbPr connection="Server=SECRETserver;User=ana" command="select"/></connection></connections>'); link(parts, "xl/_rels/workbook.xml.rels", "rIdN", "connections", "connections.xml")
    change("excel.xlsx", edit)

def slides():
    p = Presentation(); props(p.core_properties)
    s = p.slides.add_slide(p.slide_layouts[1]); s.shapes.title.text = "Visible title"; s.placeholders[1].text = "First point\nSecond point ñ €"
    s.notes_slide.notes_text_frame.text = "SECRETnotes"; s.shapes.add_textbox(Inches(-4), Inches(1), Inches(3), Inches(1)).text_frame.text = "SECRETbeside"
    x = s.shapes.add_textbox(Inches(1), Inches(6), Inches(3), Inches(1)); x.text_frame.text = "SECRETswitchedoff"; x._element.nvSpPr.cNvPr.set("hidden", "1")
    h = p.slides.add_slide(p.slide_layouts[5]); h.shapes.title.text = "SECRETslide"; h._element.set("show", "0")
    c = p.slides.add_slide(p.slide_layouts[5]); c.shapes.title.text = "Chart and photo"
    data = CategoryChartData(); data.categories = ["East", "West"]; data.add_series("Units", (12, 34))
    c.shapes.add_chart(XL_CHART_TYPE.COLUMN_CLUSTERED, Inches(1), Inches(2), Inches(4), Inches(3), data)
    i = c.shapes.add_picture(photo(), Inches(5.5), Inches(2), Inches(3)); i.crop_left = .25; i.crop_right = .25; i.name = "C:\\Users\\SECRETuser\\photo.jpg"
    p.save(OUT + "slides.pptx")
    def edit(parts):
        company(parts); P = 'xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"'
        part(parts, "ppt/commentAuthors.xml", "application/vnd.openxmlformats-officedocument.presentationml.commentAuthors+xml", f'<p:cmAuthorLst {P}><p:cmAuthor id="0" name="SECRETreviewer" initials="SR" lastIdx="1" clrIdx="0"/></p:cmAuthorLst>'); link(parts, "ppt/_rels/presentation.xml.rels", "rIdQ", "commentAuthors", "commentAuthors.xml")
        part(parts, "ppt/comments/comment1.xml", "application/vnd.openxmlformats-officedocument.presentationml.comments+xml", f'<p:cmLst {P}><p:cm authorId="0" dt="2026-04-05T10:11:12.000" idx="1"><p:pos x="10" y="10"/><p:text>COMMENTtext to check</p:text></p:cm></p:cmLst>'); link(parts, "ppt/slides/_rels/slide1.xml.rels", "rIdQ", "comments", "../comments/comment1.xml")
        # The workbook behind the chart holds more than the chart shows.
        for n in [n for n in parts if n.startswith("ppt/embeddings/")]:
            w = openpyxl.load_workbook(io.BytesIO(parts[n])); w.create_sheet("More")["A1"] = "SECRETembedded"; o = io.BytesIO(); w.save(o); parts[n] = o.getvalue()
    change("slides.pptx", edit)

word("word.docx", True); word("wordplain.docx", False); excel(); slides()
# Files that must be refused without trouble.
with zipfile.ZipFile(OUT + "bomb.docx", "w", zipfile.ZIP_DEFLATED) as z: z.writestr("[Content_Types].xml", "<Types/>"); z.writestr("word/document.xml", b"\0" * 400_000_000)
open(OUT + "old.doc", "wb").write(bytes.fromhex("D0CF11E0A1B11AE1") + b"\0" * 600)
with zipfile.ZipFile(OUT + "doctype.docx", "w") as z:
    s = zipfile.ZipFile(OUT + "wordplain.docx")
    for n in s.namelist(): z.writestr(n, s.read(n).replace(b"<w:document", b'<!DOCTYPE x [<!ENTITY a "boom">]><w:document', 1) if n == "word/document.xml" else s.read(n))
with zipfile.ZipFile(OUT + "macros.docm", "w") as z:
    s = zipfile.ZipFile(OUT + "wordplain.docx")
    for n in s.namelist(): z.writestr(n, s.read(n).replace(b"wordprocessingml.document.main", b"wordprocessingml.document.macroEnabled.main"))
    z.writestr("word/vbaProject.bin", b"x")
d = open(OUT + "wordplain.docx", "rb").read(); open(OUT + "half.docx", "wb").write(d[:len(d) // 2])
