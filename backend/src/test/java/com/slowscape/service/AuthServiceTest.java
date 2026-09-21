package com.slowscape.service;

import com.slowscape.repo.UserRepo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {
    @Mock UserRepo userRepo;
    @InjectMocks AuthService authService;

    @Test
    void concurrentDuplicateRegistrationReturnsConflictResult() {
        when(userRepo.existsByEmail("user@example.com")).thenReturn(false);
        when(userRepo.existsByUsername("user")).thenReturn(false);
        when(userRepo.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThat(authService.register("user", "USER@Example.com", "password-123")).isNull();
    }

    @Test
    void productionRejectsMissingOrKnownDevelopmentJwtSecret() {
        assertThatThrownBy(() -> AuthService.signingKey("", true))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> AuthService.signingKey("local-development-only-change-this-jwt-secret", false))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> AuthService.signingKey("too-short", true))
                .isInstanceOf(IllegalStateException.class);
        assertThat(AuthService.signingKey("a-unique-random-secret-with-at-least-32-bytes", true)).isNotNull();
    }
}
