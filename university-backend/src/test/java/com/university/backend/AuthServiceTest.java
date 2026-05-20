package com.university.backend;

import com.university.backend.dto.request.LoginRequest;
import com.university.backend.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
class AuthServiceTest {

    @Autowired
    AuthService authService;

    @Test
    void loginWithWrongPassword_shouldThrow() {
        LoginRequest req = new LoginRequest();
        req.setUsername("nonexistent_user");
        req.setPassword("wrongpass");

        assertThatThrownBy(() -> authService.loginStepOne(req))
                .isInstanceOf(Exception.class);
    }
}
