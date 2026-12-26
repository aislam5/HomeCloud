package com.homecloud.files;

import jakarta.servlet.http.HttpServletRequest;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.commons.fileupload2.core.MultipartInput;
import org.apache.commons.fileupload2.jakarta.servlet6.JakartaServletFileUpload;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

final class UploadRequest {
    static final int ENVELOPE_BYTES = 16 * 1024;
    private static final int PART_HEADER_BYTES = 4096;
    private static final String BINARY = MediaType.APPLICATION_OCTET_STREAM_VALUE;

    private UploadRequest() {}

    static FileService.Upload read(HttpServletRequest request, long maxBytes) {
        String contentType = request.getContentType();
        if (!multipart(contentType)) {
            throw new FileError(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                    "Upload files as multipart/form-data.");
        }
        long length = request.getContentLengthLong();
        if (length > maxBytes + ENVELOPE_BYTES) {
            throw FileError.tooLarge();
        }
        try {
            var headers = new JakartaServletFileUpload<>();
            byte[] boundary = headers.getBoundary(contentType);
            if (boundary == null || boundary.length == 0 || boundary.length > 70) {
                throw FileError.invalid("Supply a valid multipart boundary.");
            }
            var source = new PrefixLimitedInput(request.getInputStream());
            var form = MultipartInput.builder().setInputStream(source).setBoundary(boundary)
                    .setMaxPartHeaderSize(PART_HEADER_BYTES).setCharset(StandardCharsets.UTF_8).get();
            if (!form.skipPreamble()) {
                throw FileError.invalid("The file part is required.");
            }
            var part = headers.getParsedHeaders(form.readHeaders());
            var disposition = disposition(part.getHeader("Content-Disposition"));
            UUID folder = null;
            if ("folderId".equals(disposition.getName()) && disposition.getFilename() == null) {
                byte[] id = form.newInputStream().readNBytes(37);
                if (id.length != 36 || !form.readBoundary()) {
                    throw FileError.invalid("Supply a folder UUID followed by a file part.");
                }
                folder = uuid(new String(id, StandardCharsets.US_ASCII));
                part = headers.getParsedHeaders(form.readHeaders());
                disposition = disposition(part.getHeader("Content-Disposition"));
            }
            if (!"file".equals(disposition.getName()) || disposition.getFilename() == null) {
                throw FileError.invalid("Send one file part after the optional folderId.");
            }
            source.allowBody(maxBytes);
            long bound = length < 0 ? maxBytes : Math.min(length, maxBytes);
            return new FileService.Upload(folder, disposition.getFilename(), mime(part.getHeader("Content-Type")),
                    bound, new FilePartInput(form.newInputStream()), () -> validateEnd(form));
        } catch (IllegalArgumentException | IOException failure) {
            throw FileError.invalid("The multipart upload is invalid.");
        }
    }

    private static boolean multipart(String value) {
        if (value == null) {
            return false;
        }
        try {
            return MediaType.MULTIPART_FORM_DATA.includes(MediaType.parseMediaType(value));
        } catch (IllegalArgumentException failure) {
            return false;
        }
    }

    static UUID uuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) {
                return id;
            }
        } catch (IllegalArgumentException failure) {
            // Use one error for malformed and noncanonical UUIDs.
        }
        throw FileError.invalid("Supply a valid UUID.");
    }

    private static ContentDisposition disposition(String value) {
        if (value == null) {
            throw FileError.invalid("Every upload part must use form-data disposition.");
        }
        var disposition = ContentDisposition.parse(value);
        if (!disposition.isFormData()) {
            throw FileError.invalid("Every upload part must use form-data disposition.");
        }
        return disposition;
    }

    private static String mime(String supplied) {
        if (supplied != null) {
            try {
                var media = MediaType.parseMediaType(supplied);
                String value = media.getType() + "/" + media.getSubtype();
                if (media.isConcrete() && value.length() <= 255) {
                    return value;
                }
            } catch (IllegalArgumentException ignored) {
                // Record an ordinary binary type when the client omits a valid concrete type.
            }
        }
        return BINARY;
    }

    private static void validateEnd(MultipartInput form) {
        try {
            if (form.readBoundary()) {
                throw FileError.invalid("The file must be the last upload part.");
            }
        } catch (IOException failure) {
            throw FileError.invalid("The multipart upload ended unexpectedly.");
        }
    }

    private static final class PrefixLimitedInput extends FilterInputStream {
        private long remaining = ENVELOPE_BYTES;

        PrefixLimitedInput(InputStream input) {
            super(input);
        }

        void allowBody(long maxBytes) {
            remaining += maxBytes;
        }

        @Override
        public int read(byte[] bytes, int offset, int count) throws IOException {
            if (remaining == 0 && count != 0) {
                throw FileError.tooLarge();
            }
            int read = in.read(bytes, offset, (int) Math.min(remaining, count));
            if (read > 0) {
                remaining -= read;
            }
            return read;
        }

        @Override
        public int read() throws IOException {
            if (remaining == 0) {
                throw FileError.tooLarge();
            }
            int read = in.read();
            if (read >= 0) {
                remaining--;
            }
            return read;
        }
    }

    private static final class FilePartInput extends FilterInputStream {
        FilePartInput(InputStream input) {
            super(input);
        }

        @Override
        public int read() {
            try {
                return in.read();
            } catch (IOException failure) {
                throw FileError.invalid("The multipart upload ended unexpectedly.");
            }
        }

        @Override
        public int read(byte[] bytes, int offset, int count) {
            try {
                return in.read(bytes, offset, count);
            } catch (IOException failure) {
                throw FileError.invalid("The multipart upload ended unexpectedly.");
            }
        }
    }
}
