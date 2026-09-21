package com.slowscape.controller;

import com.slowscape.model.ApiResponse;
import com.slowscape.model.LoginRequest;
import com.slowscape.model.RegisterRequest;
import com.slowscape.service.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 认证控制层：注册 / 登录 / 当前用户。 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<Map<String, Object>>> register(@RequestBody RegisterRequest body) {
        String username = body.getUsername() != null ? body.getUsername().trim() : "";
        String email = body.getEmail() != null ? body.getEmail().trim() : "";
        String password = body.getPassword() != null ? body.getPassword() : "";

        if (username.length() < 2 || username.length() > 32)
            return ResponseEntity.badRequest().body(ApiResponse.fail(4001, "用户名需为 2～32 个字符"));
        if (email.isBlank() || !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"))
            return ResponseEntity.badRequest().body(ApiResponse.fail(4002, "请输入合法邮箱"));
        if (password.length() < 8 || password.length() > 128)
            return ResponseEntity.badRequest().body(ApiResponse.fail(4003, "密码需为 8～128 个字符"));

        AuthService.UserProfile profile = auth.register(username, email, password);
        if (profile == null)
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.fail(4004, "用户名或邮箱已被注册"));
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(session(profile)));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<Map<String, Object>>> login(@RequestBody LoginRequest body) {
        String login = body.getLogin() != null ? body.getLogin().trim() : "";
        String password = body.getPassword() != null ? body.getPassword() : "";
        if (login.isBlank() || password.isBlank())
            return ResponseEntity.badRequest().body(ApiResponse.fail(4010, "请输入账号和密码"));

        AuthService.UserProfile profile = auth.login(login, password);
        if (profile == null)
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.fail(4011, "账号或密码错误"));
        return ResponseEntity.ok(ApiResponse.ok(session(profile)));
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<Map<String, Object>>> me(
            @AuthenticationPrincipal AuthService.UserProfile profile) {
        return ResponseEntity.ok(ApiResponse.ok(Map.of(
                "id", profile.id(), "username", profile.username(), "email", profile.email(), "role", profile.role()
        )));
    }

    private Map<String, Object> session(AuthService.UserProfile profile) {
        return Map.of(
                "token", auth.createToken(profile),
                "user", Map.of("id", profile.id(), "username", profile.username(),
                        "email", profile.email(), "role", profile.role())
        );
    }
}
