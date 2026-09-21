package com.slowscape.service;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.slowscape.entity.UserEntity;
import com.slowscape.repo.UserRepo;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String OLD_DEVELOPMENT_SECRET = "local-development-only-change-this-jwt-secret";
    private final UserRepo userRepo;
    private SecretKey jwtKey;

    public AuthService(UserRepo userRepo) {
        this.userRepo = userRepo;
    }

    @PostConstruct
    void init() {
        String secret = System.getenv("JWT_TOKEN_SECRET");
        boolean production = "true".equalsIgnoreCase(System.getenv("SLOWSCAPE_PRODUCTION"));
        if (secret == null || secret.isBlank()) {
            if (production) throw new IllegalStateException("正式环境必须设置 JWT_TOKEN_SECRET");
            log.warn("[Auth] 未设置 JWT_TOKEN_SECRET，本次启动使用临时随机密钥；重启后现有登录会失效");
        }
        this.jwtKey = signingKey(secret, production);

        // 种子管理员（账号/密码/邮箱可用环境变量覆盖）
        String adminUser = envOr("ADMIN_USERNAME", "admin");
        String adminPass = envOr("ADMIN_PASSWORD", "");
        String adminEmail = envOr("ADMIN_EMAIL", "admin@mansu.app");
        if (!adminPass.isBlank() && !userRepo.existsByUsername(adminUser)) {
            String hash = BCrypt.withDefaults().hashToString(10, adminPass.toCharArray());
            UserEntity admin = new UserEntity(UUID.randomUUID().toString(), adminUser, adminEmail, hash);
            admin.setRole("admin");
            userRepo.save(admin);
        }
        if (adminPass.isBlank()) {
            log.info("[Auth] 未设置 ADMIN_PASSWORD，跳过种子管理员创建");
        }
    }

    private static String envOr(String key, String def) {
        String v = System.getenv(key);
        return (v == null || v.isBlank()) ? def : v;
    }

    public UserProfile register(String username, String email, String password) {
        String normalizedEmail = normalizeEmail(email);
        if (userRepo.existsByEmail(normalizedEmail)) return null;
        if (userRepo.existsByUsername(username)) return null;
        String id = UUID.randomUUID().toString();
        String hash = BCrypt.withDefaults().hashToString(10, password.toCharArray());
        UserEntity u = new UserEntity(id, username, normalizedEmail, hash);
        try {
            userRepo.saveAndFlush(u);
            return new UserProfile(id, username, normalizedEmail, "user");
        } catch (DataIntegrityViolationException duplicateRace) {
            // exists 检查和写入之间仍可能有并发注册，以唯一索引结果为准。
            return null;
        }
    }

    static SecretKey signingKey(String configured, boolean production) {
        if (configured == null || configured.isBlank()) {
            if (production) throw new IllegalStateException("正式环境必须设置 JWT_TOKEN_SECRET");
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            return Keys.hmacShaKeyFor(random);
        }
        if (OLD_DEVELOPMENT_SECRET.equals(configured))
            throw new IllegalStateException("不能使用已公开的开发 JWT 密钥");
        byte[] bytes = configured.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) throw new IllegalStateException("JWT_TOKEN_SECRET 至少需要 32 字节");
        return Keys.hmacShaKeyFor(bytes);
    }

    public UserProfile login(String emailOrUsername, String password) {
        UserEntity user = userRepo.findByEmail(normalizeEmail(emailOrUsername)).orElse(null);
        if (user == null) user = userRepo.findByUsername(emailOrUsername).orElse(null);
        if (user == null) return null;
        BCrypt.Result r = BCrypt.verifyer().verify(password.toCharArray(), user.getPasswordHash());
        if (!r.verified) return null;
        return new UserProfile(user.getId(), user.getUsername(), user.getEmail(), user.getRole());
    }

    public String createToken(UserProfile profile) {
        Date now = new Date();
        return Jwts.builder()
                .subject(profile.id())
                .claim("username", profile.username())
                .claim("email", profile.email())
                .claim("role", profile.role())
                .issuedAt(now)
                .expiration(new Date(now.getTime() + 48 * 3_600_000L))
                .signWith(jwtKey)
                .compact();
    }

    public UserProfile verifyToken(String token) {
        try {
            Claims c = Jwts.parser().verifyWith(jwtKey).build().parseSignedClaims(token).getPayload();
            return new UserProfile(c.getSubject(),
                c.get("username", String.class), c.get("email", String.class), c.get("role", String.class));
        } catch (Exception e) {
            return null;
        }
    }

    private static String normalizeEmail(String e) {
        return e == null ? "" : e.trim().toLowerCase();
    }

    public record UserProfile(String id, String username, String email, String role) {
        public boolean isAdmin() { return "admin".equals(role); }
    }
}
