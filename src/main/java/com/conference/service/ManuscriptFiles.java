package com.conference.service;

import com.conference.model.Manuscript;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdfparser.PDFParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/** Reads and exports manuscript files without opening them in an external application. */
public final class ManuscriptFiles {
    private static final byte[] PDF_HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] COMPOUND_HEADER = {
        (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
    };
    private static final byte[] WORD_STREAM = "WordDocument\0".getBytes(StandardCharsets.UTF_16LE);

    private ManuscriptFiles() { }

    public static Manuscript read(Path path) {
        if (!Files.isRegularFile(path)) throw new IllegalArgumentException("Choose an existing manuscript file.");
        Manuscript.Format format = Manuscript.Format.fromFilename(path.getFileName().toString());
        try (InputStream stream = Files.newInputStream(path)) {
            Manuscript manuscript = new Manuscript(format, stream.readNBytes(Manuscript.MAX_BYTES + 1));
            boolean valid = switch (format) {
                case PDF -> isPdf(manuscript.content());
                case DOCX -> isWordPackage(path);
                case DOC -> isWordCompoundFile(manuscript.content());
            };
            if (!valid) throw new IllegalArgumentException("The selected file does not match its " + format + " extension.");
            return manuscript;
        } catch (IOException e) {
            throw new IllegalStateException("Could not read the manuscript file. Check that it is available and readable.", e);
        }
    }

    private static boolean isPdf(byte[] content) {
        if (!matches(content, 0, PDF_HEADER)) return false;

        try (var source = new RandomAccessReadBuffer(content);
             PDDocument document = new PDFParser(source).parse(false)) {
            if (document.getNumberOfPages() > 0) return true;
            throw new IllegalArgumentException("The selected PDF has no pages. Choose a PDF with at least one page.");
        } catch (InvalidPasswordException e) {
            // Password-protected PDFs can still be stored and shared as attachments.
            return true;
        } catch (IOException e) {
            throw new IllegalArgumentException("The selected PDF is damaged or unreadable. Choose a PDF that opens in a reader.", e);
        }
    }

    private static boolean isWordPackage(Path path) throws IOException {
        // Inspect the package's entry index without extracting document content.
        try (ZipFile zip = new ZipFile(path.toFile())) {
            var document = zip.getEntry("word/document.xml");
            return document != null && !document.isDirectory() && document.getSize() > 0
                    && zip.getEntry("[Content_Types].xml") != null;
        } catch (ZipException e) {
            return false;
        }
    }

    private static boolean isWordCompoundFile(byte[] content) {
        if (!matches(content, 0, COMPOUND_HEADER)) return false;
        // Compound-file directory entries occupy aligned 128-byte records.
        for (int offset = 512; offset + WORD_STREAM.length <= content.length; offset += 128) {
            if (matches(content, offset, WORD_STREAM)) return true;
        }
        return false;
    }

    private static boolean matches(byte[] content, int offset, byte[] value) {
        return offset + value.length <= content.length
                && Arrays.equals(content, offset, offset + value.length, value, 0, value.length);
    }

    public static void write(Path target, Manuscript manuscript, boolean replace) {
        Path destination = target.toAbsolutePath();
        try {
            Path temporary = Files.createTempFile(destination.getParent(), ".manuscript-", ".tmp");
            try {
                Files.write(temporary, manuscript.content());
                if (replace) {
                    try {
                        Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE,
                                StandardCopyOption.REPLACE_EXISTING);
                    } catch (AtomicMoveNotSupportedException e) {
                        Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
                    }
                } else {
                    Files.move(temporary, destination);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (FileAlreadyExistsException e) {
            throw new IllegalStateException("A file already exists at that location. Choose a different filename.", e);
        } catch (IOException e) {
            throw new IllegalStateException("Could not save the manuscript to the selected location.", e);
        }
    }
}
