package com.slowscape.repo;

import com.slowscape.entity.GenerationTaskEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;

public interface GenerationTaskRepo extends JpaRepository<GenerationTaskEntity, String> {
    long countByStatusIn(Collection<String> statuses);
}
