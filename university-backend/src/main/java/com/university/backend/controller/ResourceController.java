package com.university.backend.controller;

import com.university.backend.entity.CourseResource;
import com.university.backend.entity.User;
import com.university.backend.repository.CourseResourceRepository;
import com.university.backend.repository.ModuleRepository;
import com.university.backend.repository.UserRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/resources")
public class ResourceController {

    /** Whitelist of permitted file extensions for course resources. */
    private static final Set<String> ALLOWED_EXTS = Set.of(
        "pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "odt", "ods", "odp",
        "txt", "csv", "md", "rtf",
        "png", "jpg", "jpeg", "gif", "webp",
        "mp3", "wav", "mp4", "mov", "webm",
        "zip"
    );

    /**
     * Whitelist of permitted MIME types. Anything else — particularly text/html
     * and image/svg+xml — is rejected because the same file is later served
     * back from /uploads/** and could otherwise trigger stored XSS.
     */
    private static final Set<String> ALLOWED_MIMES = Set.of(
        "application/pdf",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
        "application/rtf",
        "text/plain", "text/csv", "text/markdown",
        "image/png", "image/jpeg", "image/gif", "image/webp",
        "audio/mpeg", "audio/wav", "audio/x-wav",
        "video/mp4", "video/quicktime", "video/webm",
        "application/zip", "application/x-zip-compressed"
    );

    private static final long MAX_FILE_SIZE_BYTES = 50L * 1024 * 1024; // 50 MB

    private final CourseResourceRepository resourceRepo;
    private final ModuleRepository         moduleRepo;
    private final UserRepository           userRepo;

    public ResourceController(CourseResourceRepository resourceRepo, ModuleRepository moduleRepo, UserRepository userRepo) {
        this.resourceRepo = resourceRepo;
        this.moduleRepo = moduleRepo;
        this.userRepo = userRepo;
    }


    @GetMapping
    @PreAuthorize("hasAnyAuthority('TEACHER','STUDENT','ADMIN')")
    public ResponseEntity<?> getForModule(@RequestParam("module_id") Integer moduleId) {
        List<CourseResource> resources =
                resourceRepo.findByModuleModuleIdOrderByChapterNumberAscResourceOrderAsc(moduleId);
        return ResponseEntity.ok(resources.stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("resource_id",    r.getResourceId());
            m.put("module_id",      r.getModule().getModuleId());
            m.put("module_name",    r.getModule().getName());
            m.put("teacher_id",     r.getTeacher() != null ? r.getTeacher().getUserId() : null);
            m.put("teacher_name",   r.getTeacher() != null ? r.getTeacher().getFullName() : "Unknown");
            m.put("title",          r.getTitle());
            m.put("description",    r.getDescription() != null ? r.getDescription() : "");
            m.put("resource_type",  r.getResourceType() != null ? r.getResourceType().name() : "DOCUMENT");
            m.put("file_url",       r.getFileUrl() != null ? r.getFileUrl() : "");
            m.put("chapter_name",   r.getChapterName() != null ? r.getChapterName() : "");
            m.put("chapter_number", r.getChapterNumber() != null ? r.getChapterNumber() : 1);
            m.put("resource_order", r.getResourceOrder() != null ? r.getResourceOrder() : 1);
            m.put("uploaded_at",    r.getUploadedAt() != null ? r.getUploadedAt().toString() : "");
            m.put("is_public",      r.isPublic());
            return m;
        }).toList());
    }

    @PostMapping(consumes = "multipart/form-data")
    @PreAuthorize("hasAuthority('TEACHER')")
    public ResponseEntity<?> uploadResource(
            @RequestParam("module_id")      Integer moduleId,
            @RequestParam("title")          String  title,
            @RequestParam(value = "description",    required = false) String description,
            @RequestParam(value = "resource_type",  defaultValue = "DOCUMENT") String resourceType,
            @RequestParam(value = "chapter_name",   required = false) String chapterName,
            @RequestParam(value = "chapter_number", defaultValue = "1") Integer chapterNumber,
            @RequestParam(value = "resource_order", defaultValue = "1") Integer resourceOrder,
            @RequestParam(value = "is_public",      defaultValue = "true") Boolean isPublic,
            @RequestParam(value = "file",           required = false) MultipartFile file,
            @AuthenticationPrincipal UserDetails principal) {

        User teacher = userRepo.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));

        String fileUrl = null;
        if (file != null && !file.isEmpty()) {
            try {
                validateFile(file);
            } catch (IllegalArgumentException e) {
                return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
            }
            fileUrl = saveFile(file, moduleId);
        }

        CourseResource resource = new CourseResource();
        resource.setModule(moduleRepo.getReferenceById(moduleId));
        resource.setTeacher(teacher);
        resource.setTitle(title);
        resource.setDescription(description);
        resource.setResourceType(
            com.university.backend.enums.ResourceType.valueOf(resourceType.toUpperCase()));
        resource.setFileUrl(fileUrl);
        resource.setChapterName(chapterName);
        resource.setChapterNumber(chapterNumber);
        resource.setResourceOrder(resourceOrder);
        resource.setPublic(isPublic);
        resource.setUploadedAt(LocalDateTime.now());

        CourseResource saved = resourceRepo.save(resource);
        return ResponseEntity.status(201).body(Map.of(
            "resource_id",   saved.getResourceId(),
            "title",         saved.getTitle(),
            "resource_type", saved.getResourceType().name(),
            "file_url",      saved.getFileUrl() != null ? saved.getFileUrl() : ""
        ));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('TEACHER','ADMIN')")
    public ResponseEntity<?> deleteResource(
            @PathVariable Integer id,
            @AuthenticationPrincipal UserDetails principal) {

        CourseResource resource = resourceRepo.findById(id)
                .orElseThrow(() -> new RuntimeException("Resource not found"));

        User caller = userRepo.findByUsername(principal.getUsername())
                .orElseThrow(() -> new RuntimeException("User not found"));

        boolean isOwner = resource.getTeacher() != null &&
                          resource.getTeacher().getUserId().equals(caller.getUserId());
        boolean isAdmin = caller.getRole().name().equals("ADMIN");

        if (!isOwner && !isAdmin) {
            return ResponseEntity.status(403).body(Map.of("error", "Forbidden"));
        }

        resourceRepo.deleteById(id);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private void validateFile(MultipartFile file) {
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new IllegalArgumentException("File too large (max 50 MB).");
        }
        String original = file.getOriginalFilename();
        if (original == null || original.isBlank()) {
            throw new IllegalArgumentException("Missing filename.");
        }
        int dot = original.lastIndexOf('.');
        if (dot < 0 || dot == original.length() - 1) {
            throw new IllegalArgumentException("File must have an extension.");
        }
        String ext = original.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!ALLOWED_EXTS.contains(ext)) {
            throw new IllegalArgumentException("File extension not allowed: ." + ext);
        }
        String mime = file.getContentType();
        if (mime == null || !ALLOWED_MIMES.contains(mime.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("File MIME type not allowed: " + mime);
        }
    }

    private String saveFile(MultipartFile file, Integer moduleId) {
        try {
            String original = file.getOriginalFilename();
            // extension already validated; sanitize remaining characters
            String safeName = original.replaceAll("[^a-zA-Z0-9._-]", "_");
            // Defensive: reject filenames that would still try to traverse.
            if (safeName.contains("..") || safeName.startsWith("/") || safeName.startsWith("\\")) {
                throw new IllegalArgumentException("Invalid filename.");
            }
            String filename = System.currentTimeMillis() + "_" + safeName;
            Path dir = Paths.get("uploads", "modules", String.valueOf(moduleId));
            Files.createDirectories(dir);
            Files.copy(file.getInputStream(), dir.resolve(filename));
            return "/uploads/modules/" + moduleId + "/" + filename;
        } catch (IOException e) {
            throw new RuntimeException("Failed to store file: " + e.getMessage(), e);
        }
    }
}