package com.homecloud.files;

import com.homecloud.auth.AccountPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/files")
class FileController {
    private final FileService files;
    private final DeleteService deletes;
    private final long maxUploadBytes;

    FileController(FileService files, DeleteService deletes,
            @Value("${homecloud.storage.max-upload-bytes}") long maxUploadBytes) {
        if (maxUploadBytes <= 0 || maxUploadBytes > Long.MAX_VALUE - UploadRequest.ENVELOPE_BYTES) {
            throw new IllegalArgumentException("Set a positive maximum upload size with room for the multipart envelope.");
        }
        this.files = files;
        this.deletes = deletes;
        this.maxUploadBytes = maxUploadBytes;
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@AuthenticationPrincipal AccountPrincipal account, @PathVariable String id) {
        deletes.delete(account.id(), UploadRequest.uuid(id));
        return ResponseEntity.noContent().build();
    }

    @PostMapping
    ResponseEntity<FileResponse> upload(@AuthenticationPrincipal AccountPrincipal account, HttpServletRequest request) {
        var result = files.upload(account.id(), UploadRequest.read(request, maxUploadBytes));
        return ResponseEntity.created(URI.create("/api/v1/files/" + result.id() + "/download")).body(result);
    }

    @GetMapping("/{id}/download")
    void download(@AuthenticationPrincipal AccountPrincipal account, @PathVariable String id,
            HttpServletResponse response) throws IOException {
        var download = files.download(account.id(), UploadRequest.uuid(id));
        try (var bytes = download.bytes()) {
            var attachment = ContentDisposition.attachment()
                    .filename(download.file().name(), StandardCharsets.UTF_8).build();
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, attachment.toString());
            response.setContentLengthLong(download.file().sizeBytes());
            bytes.transferTo(response.getOutputStream());
        } catch (IOException failure) {
            if (response.isCommitted()) {
                throw failure;
            }
            response.resetBuffer();
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, null);
            response.setHeader(HttpHeaders.CONTENT_LENGTH, null);
            response.setContentType(null);
            throw FileError.storageUnavailable();
        }
    }
}
