package io.aibot.agent.library;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class LibraryControllerTest {
    @TempDir Path root;
    JdbcTemplate jdbc;
    LibraryController library;

    @BeforeEach void init() throws Exception {
        jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:sqlite:" + root.resolve("test.db")));
        jdbc.execute("""
            CREATE TABLE library_files (id TEXT PRIMARY KEY, original_name TEXT, stored_name TEXT, mime_type TEXT,
                size_bytes INTEGER, origin TEXT, extracted_text TEXT, created_at TEXT DEFAULT CURRENT_TIMESTAMP)
            """);
        library = new LibraryController(jdbc, root.toString());
    }

    @Test void readablePdfProvidesIsolatedPreviewAndOriginalDownload() throws Exception {
        var bytes = pdf("AIBOT bounded PDF excerpt Q227");
        var item = upload("results.pdf", "application/pdf", bytes);
        var id = (String) item.get("id");
        assertEquals("text", item.get("previewKind"));
        assertTrue(text(id).contains("Q227"));
        assertTrue(library.preview(id).getHeaders().getFirst("Content-Security-Policy").contains("sandbox"));
        assertArrayEquals(bytes, library.download(id).getBody().getContentAsByteArray());
        assertTrue(library.download(id).getHeaders().getContentDisposition().isAttachment());
        assertTrue(jdbc.queryForObject("SELECT extracted_text FROM library_files WHERE id=?", String.class, id).contains("Q227"));
    }

    @Test void officeExcerptHandlesAcrossFormats() throws Exception {
        var doc = upload("contract.docx","application/octet-stream",zip(Map.of("word/document.xml",
            "<document><p><r><t>合同条款A-37</t></r></p><p><r><t>验收记录</t></r></p></document>")));
        assertEquals("合同条款A-37\n验收记录", text((String)doc.get("id")));
        var slides = upload("review.pptx","application/octet-stream",zip(Map.of(
            "ppt/slides/slide1.xml","<slide><p><t>回顾</t></p></slide>", "ppt/slides/slide2.xml","<slide><p><t>进展</t></p></slide>")));
        assertTrue(text((String)slides.get("id")).contains("进展"));
        var sheet = upload("ledger.xlsx","application/octet-stream",zip(Map.of(
            "xl/sharedStrings.xml","<sst><si><t>费用总计</t></si></sst>",
            "xl/worksheets/sheet1.xml","<worksheet><row><c t='s'><v>0</v></c><c><v>123</v></c></row></worksheet>")));
        assertEquals("费用总计\t123", text((String)sheet.get("id")));
    }

    @Test void activeMediaNotInlinedAndMalformedStillDownloads() throws Exception {
        byte[] raw = "<svg />".getBytes(StandardCharsets.UTF_8);
        var svg = upload("active.svg","image/svg+xml",raw);
        assertNull(svg.get("previewUrl"));
        assertThrows(ResponseStatusException.class,()->library.preview((String)svg.get("id")));
        assertArrayEquals(raw,library.download((String)svg.get("id")).getBody().getContentAsByteArray());
        var broken = upload("bad.pdf", "application/pdf", raw);
        assertThrows(ResponseStatusException.class,()->library.preview((String)broken.get("id")));
        assertArrayEquals(raw,library.download((String)broken.get("id")).getBody().getContentAsByteArray());
    }

    @Test void officeXmlDoesNotReadExternalFile() throws Exception {
        Path secret = root.resolve("not-an-attachment.txt");
        Files.writeString(secret, "PRIVATE_NOT_ATTACHMENT");
        var doc = upload("invalid.docx","application/octet-stream",zip(Map.of("word/document.xml",
            "<!DOCTYPE doc [<!ENTITY external SYSTEM '" + secret.toUri() + "'>]><doc><p><t>&external;</t></p></doc>")));
        assertThrows(ResponseStatusException.class,()->library.preview((String)doc.get("id")));
        assertEquals("",jdbc.queryForObject("SELECT extracted_text FROM library_files WHERE id=?",String.class,doc.get("id")));
    }

    @Test void upgradesLegacyPdfOnDemandAndBoundedTextIsPlain() throws Exception {
        byte[] raw = pdf("previously uploaded");
        Files.write(root.resolve("library/legacy.pdf"),raw);
        jdbc.update("INSERT INTO library_files(id,original_name,stored_name,mime_type,size_bytes,origin,extracted_text) VALUES ('old','old.pdf','legacy.pdf','application/pdf',?,'input','')",raw.length);
        assertEquals("text",library.list("", "input").getFirst().get("previewKind"));
        assertEquals("previously uploaded",text("old"));
        assertEquals("previously uploaded",jdbc.queryForObject("SELECT extracted_text FROM library_files WHERE id='old'",String.class));
        var html = upload("sample.txt", "text/html",("<b>"+"A".repeat(62_000)).getBytes(StandardCharsets.UTF_8));
        String id = (String)html.get("id");
        assertEquals(60_000,text(id).length());
        assertEquals("text/plain;charset=UTF-8",library.preview(id).getHeaders().getContentType().toString());
    }

    private String text(String id) throws Exception {
        return new String(library.preview(id).getBody().getContentAsByteArray(),StandardCharsets.UTF_8);
    }
    private Map<String,Object> upload(String name, String mime, byte[] bytes) {
        return library.upload(new MockMultipartFile("file",name,mime,bytes),"input");
    }
    private static byte[] zip(Map<String,String> entries) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try(var out=new ZipOutputStream(bytes)) {
            for (var entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
    private static byte[] pdf(String text) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var doc = new PDDocument()) {
            var page = new PDPage();
            doc.addPage(page);
            try (var content = new PDPageContentStream(doc,page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);
                content.newLineAtOffset(25,700);
                content.showText(text);
                content.endText();
            }
            doc.save(bytes);
        }
        return bytes.toByteArray();
    }
}
