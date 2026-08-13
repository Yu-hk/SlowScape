package com.slowscape.config;

import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 数据库初始化器 — Hibernate DDL 完成后，添加 pgvector 向量列。
 * 避免 JPA 的 ddl-auto 把 vector 类型转回 varchar。
 * 所有原生 SQL 集中在此，统一包事务，避免 EntityManager 在无事务上下文下执行 DML 报错。
 */
@Component
public class DatabaseInitializer {
    private static final Logger log = LoggerFactory.getLogger(DatabaseInitializer.class);

    private final EntityManager entityManager;

    public DatabaseInitializer(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** 应用启动后执行 */
    @Transactional
    public void ensureVectorColumn() {
        try {
            entityManager.createNativeQuery(
                "ALTER TABLE video_assets ADD COLUMN IF NOT EXISTS embedding vector(1536)")
                .executeUpdate();
            log.info("[DB] pgvector 列已就绪");
        } catch (Exception e) {
            // 第一次跑可能已有该列，忽略重复错误
            log.info("[DB] pgvector 列已存在或创建失败: {}", e.getMessage());
        }
    }

    /** 写入单条素材的 embedding（pgvector 文本字面量）。 */
    @Transactional
    public void updateEmbedding(String videoId, String vectorLiteral) {
        entityManager.createNativeQuery(
                "UPDATE video_assets SET embedding = CAST(:vec AS vector) WHERE video_id = :id")
                .setParameter("vec", vectorLiteral)
                .setParameter("id", videoId)
                .executeUpdate();
    }

    /** 向量相似度搜索，返回 [videoId, poster, distance] 或 null。 */
    @Transactional(readOnly = true)
    public Object[] searchEmbedding(String vectorLiteral, String excludeVideoId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery(
                "SELECT video_id, poster, embedding <-> CAST(:vec AS vector) AS dist " +
                "FROM video_assets WHERE source = 'library' AND embedding IS NOT NULL " +
                "AND (:exclude IS NULL OR video_id != :exclude) " +
                "ORDER BY dist ASC LIMIT 1")
                .setParameter("vec", vectorLiteral)
                .setParameter("exclude", excludeVideoId)
                .getResultList();
        return rows.isEmpty() ? null : rows.get(0);
    }
}
