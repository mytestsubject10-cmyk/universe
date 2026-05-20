package com.university.backend.config;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.SignedUrlService;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Walks every JSON response body just before it's serialized and rewrites
 * any "/uploads/..." string into a signed URL the browser can hit directly
 * via <img src> / <a href> without needing the Authorization header.
 *
 * Why this exists:
 *   Before this change, /uploads/** was permitAll, so any string URL the
 *   API handed out worked as a plain GET. We're now requiring authorization
 *   inside FileController, but the browser can't put a JWT on direct file
 *   references. Signing URLs at response time gives the frontend the
 *   one-shot tokenized URLs it needs without us touching every DTO.
 *
 * Performance note:
 *   We use IdentityHashMap to break out of object graphs that contain
 *   cycles (e.g. Hibernate entities with bidirectional relations leaking
 *   through into responses). HMAC-SHA-256 over a short string is fast
 *   enough that signing every URL in a list response is not a concern.
 *
 * Map immutability:
 *   Map.of(...) and Collections.unmodifiableMap return maps that throw on
 *   put(). We can't rewrite those in place. When we find one that contains
 *   a URL to sign, we copy it into a fresh LinkedHashMap with the rewritten
 *   value, and return THAT from beforeBodyWrite. The same applies to
 *   List.of(...). This is why rewrite() returns Object — either the original
 *   node (rewritten in place when possible) or a fresh copy.
 */
@ControllerAdvice
public class UploadUrlSigningAdvice implements ResponseBodyAdvice<Object> {

    private final SignedUrlService signer;
    private final UserRepository userRepo;

    public UploadUrlSigningAdvice(SignedUrlService signer, UserRepository userRepo) {
        this.signer = signer;
        this.userRepo = userRepo;
    }

    @Override
    public boolean supports(MethodParameter returnType,
                            Class<? extends org.springframework.http.converter.HttpMessageConverter<?>> converterType) {
        // We only have something useful to do for JSON responses.
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body,
                                  MethodParameter returnType,
                                  MediaType selectedContentType,
                                  Class<? extends org.springframework.http.converter.HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request,
                                  ServerHttpResponse response) {
        if (body == null) return null;

        Integer userId = currentUserId();
        if (userId == null) return body; // unauthenticated responses can't be signed for anyone
        return rewrite(body, userId, java.util.Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    /** Resolve the calling user's id from the security context, or null if anonymous. */
    private Integer currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) return null;
        String name = auth.getName();
        if (name == null) return null;
        return userRepo.findByUsername(name).map(User::getUserId).orElse(null);
    }

    // ─── recursive rewrite ─────────────────────────────────────────────

    /**
     * Returns either the original {@code node} (with in-place mutations) or
     * a replacement value. The caller is responsible for using the return
     * value rather than assuming in-place mutation.
     *
     * For Maps and Lists: we attempt in-place mutation first; if that fails
     * because the collection is immutable, we copy and return the copy.
     *
     * For arbitrary POJOs: we don't traverse them (Jackson reflection-based
     * walking is too invasive). Typed DTOs that need URL signing should
     * annotate the field with @JsonSerialize(using = SignedUploadUrlSerializer).
     */
    private Object rewrite(Object node, Integer userId, Set<Object> seen) {
        if (node == null) return null;
        if (node instanceof String s) {
            String signed = maybeSign(s, userId);
            return signed != null ? signed : s;
        }
        if (!seen.add(node)) return node;

        if (node instanceof Map<?, ?> m) {
            return rewriteMap(m, userId, seen);
        }
        if (node instanceof List<?> list) {
            return rewriteList(list, userId, seen);
        }
        return node; // arbitrary POJO — see javadoc
    }

    private Object rewriteMap(Map<?, ?> m, Integer userId, Set<Object> seen) {
        // First pass: collect any rewrites without mutating.
        Map<Object, Object> updates = null;
        for (Map.Entry<?, ?> e : m.entrySet()) {
            Object v = e.getValue();
            Object rewritten = rewrite(v, userId, seen);
            if (rewritten != v) {
                if (updates == null) updates = new java.util.LinkedHashMap<>();
                updates.put(e.getKey(), rewritten);
            }
        }
        if (updates == null) return m; // no changes
        // Try in-place. If that fails (immutable), produce a copy.
        @SuppressWarnings("unchecked")
        Map<Object, Object> mm = (Map<Object, Object>) m;
        try {
            for (Map.Entry<Object, Object> u : updates.entrySet()) {
                mm.put(u.getKey(), u.getValue());
            }
            return m;
        } catch (UnsupportedOperationException ignored) {
            Map<Object, Object> copy = new java.util.LinkedHashMap<>(m);
            copy.putAll(updates);
            return copy;
        }
    }

    private Object rewriteList(List<?> list, Integer userId, Set<Object> seen) {
        // First pass: collect updates by index.
        Map<Integer, Object> updates = null;
        for (int i = 0; i < list.size(); i++) {
            Object v = list.get(i);
            Object rewritten = rewrite(v, userId, seen);
            if (rewritten != v) {
                if (updates == null) updates = new java.util.LinkedHashMap<>();
                updates.put(i, rewritten);
            }
        }
        if (updates == null) return list;
        @SuppressWarnings("unchecked")
        List<Object> ll = (List<Object>) list;
        try {
            for (Map.Entry<Integer, Object> u : updates.entrySet()) {
                ll.set(u.getKey(), u.getValue());
            }
            return list;
        } catch (UnsupportedOperationException ignored) {
            List<Object> copy = new ArrayList<>(list);
            for (Map.Entry<Integer, Object> u : updates.entrySet()) {
                copy.set(u.getKey(), u.getValue());
            }
            return copy;
        }
    }

    private String maybeSign(String value, Integer userId) {
        if (value == null || !value.startsWith("/uploads/")) return null;
        if (value.contains("sig=")) return null; // already signed
        return signer.sign(value, userId);
    }
}
