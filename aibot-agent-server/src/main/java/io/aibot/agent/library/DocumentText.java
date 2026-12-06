package io.aibot.agent.library;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.zip.ZipFile;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.io.IOUtils;

/** Extracts a bounded text excerpt, never executes or renders embedded content. */
final class DocumentText {
    static final int EXCERPT_CHARS = 60_000;
    private static final int MAX_XML_BYTES = 2 * 1024 * 1024;
    private static final long MAX_PDF_BYTES = 5L * 1024 * 1024;
    private static final Set<String> TEXT = Set.of(".txt", ".md", ".csv", ".json", ".xml", ".log", ".yaml", ".yml", ".tsv");
    private static final Set<String> OFFICE = Set.of(".docx", ".xlsx", ".pptx");

    private DocumentText() {}

    static boolean canTry(String extension, long size) {
        return (TEXT.contains(extension) && size <= MAX_XML_BYTES) ||
            ((".pdf".equals(extension) || OFFICE.contains(extension)) && size <= MAX_PDF_BYTES);
    }

    static String excerpt(Path file, String extension) {
        try {
            long size = Files.size(file);
            if (TEXT.contains(extension) && size <= MAX_XML_BYTES) {
                return clip(Files.readString(file, StandardCharsets.UTF_8));
            }
            if (".pdf".equals(extension) && size <= MAX_PDF_BYTES) {
                try (var pdf = Loader.loadPDF(file.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
                    if (pdf.isEncrypted() || !pdf.getCurrentAccessPermission().canExtractContent()) return "";
                    var parser = new PDFTextStripper();
                    parser.setEndPage(15);
                    var output = new ExcerptWriter();
                    try { parser.writeText(pdf, output); }
                    catch (ExcerptLimit reached) { /* Return the prefix already written. */ }
                    return clip(output.value.toString());
                }
            }
            if (OFFICE.contains(extension) && size <= MAX_PDF_BYTES) return office(file, extension);
        } catch (IOException | RuntimeException | javax.xml.stream.XMLStreamException ignored) {
            // Invalid, encrypted and unsupported inputs remain available as downloads.
        }
        return "";
    }

    private static String office(Path file, String extension) throws IOException, javax.xml.stream.XMLStreamException {
        try (var zip = new ZipFile(file.toFile())) {
            if (zip.size() > 1000) return "";
            var xml = XMLInputFactory.newFactory();
            xml.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            xml.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            xml.setXMLResolver((publicId, systemId, baseUri, namespace) -> {
                throw new javax.xml.stream.XMLStreamException("External XML resources are disabled");
            });
            var out = new StringBuilder();
            if (".docx".equals(extension)) {
                add(zip, xml, "word/document.xml", Set.of("t"), Set.of("p"), out);
            } else if (".pptx".equals(extension)) {
                for (int n = 1; n <= 10 && out.length() < EXCERPT_CHARS; n++) {
                    if (!add(zip, xml, "ppt/slides/slide" + n + ".xml", Set.of("t"), Set.of("p"), out)) break;
                }
            } else {
                // Shared-string cells are resolved rather than exposing their numeric table indexes.
                for (int n = 1; n <= 5 && out.length() < EXCERPT_CHARS; n++) {
                    if (!worksheet(zip, xml, n, out)) break;
                }
            }
            return clip(out.toString());
        }
    }

    private static boolean worksheet(ZipFile zip, XMLInputFactory xml, int page, StringBuilder out)
            throws IOException, javax.xml.stream.XMLStreamException {
        var sheet = zip.getEntry("xl/worksheets/sheet" + page + ".xml");
        if (sheet == null) return false;
        var shared = new java.util.ArrayList<String>();
        var table = zip.getEntry("xl/sharedStrings.xml");
        if (table != null) {
            var bytes = bounded(zip, table);
            if (bytes.length == 0) return false;
            var reader = xml.createXMLStreamReader(new java.io.ByteArrayInputStream(bytes));
            try {
                var word = new StringBuilder();
                while (reader.hasNext()) {
                    int event = reader.next();
                    if (event == XMLStreamConstants.START_ELEMENT && "t".equals(reader.getLocalName())) word.append(reader.getElementText());
                    if (event == XMLStreamConstants.END_ELEMENT && "si".equals(reader.getLocalName())) {
                        if (shared.size() >= 20_000) return false;
                        shared.add(word.toString()); word.setLength(0);
                    }
                }
            } finally { reader.close(); }
        }
        var bytes = bounded(zip, sheet);
        if (bytes.length == 0) return false;
        var reader = xml.createXMLStreamReader(new java.io.ByteArrayInputStream(bytes));
        try {
            boolean sharedCell = false;
            while (reader.hasNext() && out.length() < EXCERPT_CHARS) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String tag = reader.getLocalName();
                    if ("c".equals(tag)) sharedCell = "s".equals(reader.getAttributeValue(null, "t"));
                    if ("v".equals(tag) || "t".equals(tag)) {
                        String val = reader.getElementText();
                        if (sharedCell && "v".equals(tag)) {
                            int index = Integer.parseInt(val);
                            val = index >= 0 && index < shared.size() ? shared.get(index) : "";
                        }
                        out.append(val).append('\t');
                    }
                }
                if (event == XMLStreamConstants.END_ELEMENT && "row".equals(reader.getLocalName())) out.append('\n');
            }
            out.append('\n');
            return true;
        } finally { reader.close(); }
    }

    private static boolean add(ZipFile zip, XMLInputFactory xml, String path, Set<String> values, Set<String> lines, StringBuilder out)
            throws IOException, javax.xml.stream.XMLStreamException {
        var entry = zip.getEntry(path);
        if (entry == null) return false;
        var bytes = bounded(zip, entry);
        if (bytes.length == 0) return false;
        var reader = xml.createXMLStreamReader(new java.io.ByteArrayInputStream(bytes));
        try {
            while (reader.hasNext() && out.length() < EXCERPT_CHARS) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT && values.contains(reader.getLocalName())) out.append(reader.getElementText());
                if (event == XMLStreamConstants.END_ELEMENT && lines.contains(reader.getLocalName())) out.append('\n');
            }
            out.append('\n');
            return true;
        } finally { reader.close(); }
    }

    private static byte[] bounded(ZipFile zip, java.util.zip.ZipEntry entry) throws IOException {
        if (entry.getSize() > MAX_XML_BYTES) return new byte[0];
        try (var stream = zip.getInputStream(entry)) {
            byte[] bytes = stream.readNBytes(MAX_XML_BYTES + 1);
            return bytes.length <= MAX_XML_BYTES ? bytes : new byte[0];
        }
    }

    private static final class ExcerptLimit extends IOException {}

    private static final class ExcerptWriter extends java.io.Writer {
        private final StringBuilder value = new StringBuilder();
        @Override public void write(char[] data, int off, int len) throws IOException {
            int kept = Math.min(EXCERPT_CHARS - value.length(), len);
            value.append(data, off, kept);
            if (kept < len) throw new ExcerptLimit();
        }
        @Override public void flush() {}
        @Override public void close() {}
    }

    private static String clip(String value) {
        String clean = value.strip();
        int end = Math.min(clean.length(), EXCERPT_CHARS);
        if (end > 0 && Character.isHighSurrogate(clean.charAt(end - 1))) end--;
        return clean.substring(0, end);
    }
}
