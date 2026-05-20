package com.university.backend.config;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.SignedUrlService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;

/**
 * Jackson serializer that wraps a String containing an "/uploads/..." path
 * into a signed URL for the currently authenticated user.
 *
 * Use case: typed DTOs (UserResponse, StudentProfileResponse) hold a
 * profile_image_url field as a plain String. The global
 * UploadUrlSigningAdvice walks Maps and Lists but not arbitrary bean
 * fields, so for those typed DTOs we annotate the field with
 *   @JsonSerialize(using = SignedUploadUrlSerializer.class)
 * and Jackson swaps in the signed form on the way out.
 *
 * Behavior:
 *  - null and empty stay null and empty (no fake signature on missing avatars).
 *  - Anything not starting with "/uploads/" is written through unchanged.
 *  - Strings that already contain "sig=" are written through unchanged
 *    (idempotency — the advice may have already signed this one).
 *  - If we can't identify the calling user (anonymous, or pre-auth context
 *    like the login response itself), we still emit the raw URL. The
 *    FileController will then reject the request unless a separate signed
 *    URL is supplied, which is the right failure mode.
 */
public class SignedUploadUrlSerializer extends StdSerializer<String> {

    /** Held statically because Jackson instantiates serializers per type and
     *  doesn't go through Spring DI by default. {@link #wire} fills these
     *  in once at startup; see SignedUrlSerializerBeanWirer. */
    private static volatile SignedUrlService signer;
    private static volatile UserRepository   userRepo;

    public SignedUploadUrlSerializer() {
        super(String.class);
    }

    /** Called from a Spring-managed configuration bean to inject the static
     *  dependencies. We use static fields because Jackson's serializer
     *  registry instantiates this class without going through the Spring
     *  container. */
    public static void wire(SignedUrlService s, UserRepository u) {
        signer   = s;
        userRepo = u;
    }

    @Override
    public void serialize(String value, JsonGenerator gen, SerializerProvider provider) throws IOException {
        if (value == null) {
            gen.writeNull();
            return;
        }
        if (!value.startsWith("/uploads/") || value.contains("sig=")) {
            gen.writeString(value);
            return;
        }
        Integer userId = currentUserId();
        if (userId == null || signer == null) {
            // Anonymous response or wiring not yet ready — emit the bare
            // URL so the controller can still reject it. Better failure
            // mode than crashing the response.
            gen.writeString(value);
            return;
        }
        gen.writeString(signer.sign(value, userId));
    }

    private static Integer currentUserId() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated() || userRepo == null) return null;
            String name = auth.getName();
            if (name == null || "anonymousUser".equals(name)) return null;
            return userRepo.findByUsername(name).map(User::getUserId).orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    /** No-op autowire stub. Real wiring happens via {@link #wire(SignedUrlService, UserRepository)}
     *  called from SignedUrlSerializerBeanWirer at startup. Kept @Autowired-free
     *  so nothing accidentally relies on Spring constructing this serializer. */
    @Autowired(required = false)
    void noop() {}
}
