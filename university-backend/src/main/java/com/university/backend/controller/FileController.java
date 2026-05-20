package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.FileAccessAuthorizer;
import com.university.backend.service.SignedUrlService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.MalformedURLException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;

/**
 * Serves files under /uploads/**.
 *
 * Authentication: a request is authenticated EITHER by a normal
 * Authorization: Bearer JWT (handled by the security filter chain) OR by
 * carrying a valid {@code sig}/{@code sigExp}/{@code sigU} query string
 * triple produced by {@link SignedUrlService}. Signed URLs exist because
 * <img src> and <a href> downloads in the browser can't carry headers, so
 * the only way for a direct file reference to authenticate is via the URL
 * itself.
 *
 * Authorization: after authentication, the resolved caller is run through
 * {@link FileAccessAuthorizer}, which looks up which row in the database
 * owns this file and decides whether the caller may read it. Admins
 * always pass, students get their own + their enrolled-module materials,
 * teachers get their owned content, etc.
 *
 * Other safeguards (unchanged from before):
 *  - Resolved path stays under the configured uploads root (path traversal).
 *  - Non-image/non-AV content forced to attachment disposition (uploaded
 *    HTML/SVG can't execute inline).
 *  - X-Content-Type-Options: nosniff.
 *
 * Failure modes: any failure — bad signature, missing JWT, file not on disk,
 * caller not allowed — returns 404. This is deliberate: we don't want to
 * leak existence vs. authorization vs. validity through different status
 * codes, because the URLs are predictable enough that a 403 would tell an
 * attacker "this file exists but isn't yours."
 */
@RestController
public class FileController {

    /** MIME prefixes that are safe to render inline in the browser. */
    private static final Set<String> INLINE_SAFE_PREFIXES = Set.of("image/", "video/", "audio/");

    private final Path uploadsRoot;
    private final FileAccessAuthorizer authorizer;
    private final UserRepository userRepository;
    private final SignedUrlService signer;

    public FileController(@Value("${file.upload-dir:./uploads}") String uploadDir,
                          FileAccessAuthorizer authorizer,
                          UserRepository userRepository,
                          SignedUrlService signer) {
        this.uploadsRoot    = Paths.get(uploadDir).toAbsolutePath().normalize();
        this.authorizer     = authorizer;
        this.userRepository = userRepository;
        this.signer         = signer;
    }

    @GetMapping("/uploads/**")
    public ResponseEntity<Resource> serveFile(HttpServletRequest request,
                                              Authentication authentication) {
        // The request URI is URL-encoded; decode it back to the form stored
        // in the DB so the authorizer's exact-match lookup works for
        // filenames containing spaces or unicode.
        String rawRequestPath = request.getRequestURI().substring("/uploads/".length());
        String decodedRequestPath = URLDecoder.decode(rawRequestPath, StandardCharsets.UTF_8);
        String storedUrl = "/uploads/" + decodedRequestPath;

        // ── Step 1: resolve the caller ─────────────────────────────────
        // Order matters: prefer the signed URL when present, because the
        // browser direct-href case has no Authorization header to fall
        // back on. JWT serves the script-driven case (fetch + header).
        User caller = null;
        String sig    = request.getParameter("sig");
        String sigExp = request.getParameter("sigExp");
        String sigU   = request.getParameter("sigU");
        if (sig != null) {
            Integer signedUserId = signer.verify(storedUrl, sig, sigExp, sigU);
            if (signedUserId != null) {
                caller = userRepository.findById(signedUserId).orElse(null);
            }
        }
        if (caller == null && authentication != null && authentication.isAuthenticated()) {
            caller = userRepository.findByUsername(authentication.getName()).orElse(null);
        }
        if (caller == null) {
            // Either no auth at all, or an invalid signature. Treat as 404
            // to avoid leaking existence — see class javadoc.
            return ResponseEntity.notFound().build();
        }

        // ── Step 2: authorize this specific file ───────────────────────
        if (!authorizer.canRead(storedUrl, caller)) {
            return ResponseEntity.notFound().build();
        }

        // ── Step 3: serve safely ──────────────────────────────────────
        try {
            // Normalise then verify the resolved path is still inside uploadsRoot.
            Path filePath = uploadsRoot.resolve(decodedRequestPath).normalize().toAbsolutePath();
            if (!filePath.startsWith(uploadsRoot)) {
                return ResponseEntity.badRequest().build();
            }

            Resource resource = new UrlResource(filePath.toUri());
            if (!resource.exists() || !resource.isReadable()) {
                return ResponseEntity.notFound().build();
            }

            String contentType = request.getServletContext().getMimeType(resource.getFilename());
            if (contentType == null) {
                contentType = "application/octet-stream";
            }

            // SVG is technically image/* but can run scripts — force download.
            boolean isSvg = "image/svg+xml".equalsIgnoreCase(contentType);
            boolean inlineSafe = !isSvg && INLINE_SAFE_PREFIXES.stream().anyMatch(contentType::startsWith);
            String disposition = inlineSafe ? "inline" : "attachment";

            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(contentType))
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            disposition + "; filename=\"" + resource.getFilename() + "\"")
                    .header("X-Content-Type-Options", "nosniff")
                    .body(resource);

        } catch (MalformedURLException e) {
            return ResponseEntity.badRequest().build();
        }
    }
}