package com.university.backend.config;

import com.university.backend.repository.UserRepository;
import com.university.backend.service.SignedUrlService;
import jakarta.annotation.PostConstruct;
import org.springframework.context.annotation.Configuration;

/**
 * Wires SignedUploadUrlSerializer's static dependencies at startup.
 *
 * Why a separate class: Jackson instantiates serializers via newInstance()
 * and bypasses Spring DI entirely, so we can't inject into the serializer
 * directly. The standard workaround is a small bridge bean that copies
 * the autowired references into static fields once during startup.
 */
@Configuration
public class SignedUrlSerializerBeanWirer {

    private final SignedUrlService signer;
    private final UserRepository   userRepo;

    public SignedUrlSerializerBeanWirer(SignedUrlService signer, UserRepository userRepo) {
        this.signer   = signer;
        this.userRepo = userRepo;
    }

    @PostConstruct
    void wire() {
        SignedUploadUrlSerializer.wire(signer, userRepo);
    }
}
