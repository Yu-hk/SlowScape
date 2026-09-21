package com.slowscape.config;

import com.slowscape.controller.ConfigController;
import com.slowscape.service.AuthService;
import com.slowscape.service.ConfigService;
import com.slowscape.service.MetricsService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ConfigController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class SecurityConfigTest {
    @Autowired MockMvc mvc;
    @MockBean AuthService authService;
    @MockBean ConfigService configService;
    @MockBean MetricsService metricsService;

    @Test
    void anonymousCannotReadRuntimeConfig() throws Exception {
        mvc.perform(get("/api/v1/config"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(4010));
    }

    @Test
    void normalUserCannotReadRuntimeConfig() throws Exception {
        when(authService.verifyToken("user-token"))
                .thenReturn(new AuthService.UserProfile("u1", "user", "user@example.com", "user"));

        mvc.perform(get("/api/v1/config").header("Authorization", "Bearer user-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(4030));
    }

    @Test
    void adminCanReadRuntimeConfig() throws Exception {
        when(authService.verifyToken("admin-token"))
                .thenReturn(new AuthService.UserProfile("a1", "admin", "admin@example.com", "admin"));
        when(configService.all()).thenReturn(Map.of("feature.r2v.auto-select", "true"));

        mvc.perform(get("/api/v1/config").header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data['feature.r2v.auto-select']").value("true"));
    }
}
