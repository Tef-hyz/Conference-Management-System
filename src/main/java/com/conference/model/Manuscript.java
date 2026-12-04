package com.conference.model;

import java.util.Locale;
import java.util.Objects;

/** The uploaded review copy. The source filename is deliberately excluded. */
public record Manuscript(Format format, byte[] content) {
    public static final int MAX_BYTES = 20 * 1024 * 1024;

    public Manuscript {
        Objects.requireNonNull(format);
        Objects.requireNonNull(content);
        if (content.length == 0) throw new IllegalArgumentException("The manuscript file is empty.");
        if (content.length > MAX_BYTES) throw new IllegalArgumentException("The manuscript file must be 20 MiB or smaller.");
        content = content.clone();
    }

    @Override public byte[] content() { return content.clone(); }

    public int size() { return content.length; }

    public enum Format {
        PDF, DOCX, DOC;

        public String extension() { return name().toLowerCase(Locale.ROOT); }

        public String filename(String paperId) { return paperId + "-manuscript." + extension(); }

        public static Format fromFilename(String filename) {
            int dot = filename.lastIndexOf('.');
            if (dot >= 0) {
                String suffix = filename.substring(dot + 1);
                for (Format format : values()) if (format.extension().equalsIgnoreCase(suffix)) return format;
            }
            throw new IllegalArgumentException("Choose a PDF or Word manuscript (.pdf, .docx or .doc).");
        }
    }
}
