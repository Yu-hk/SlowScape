package com.slowscape.repo;
import com.slowscape.entity.GenerationBudgetEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import java.util.Optional;
public interface GenerationBudgetRepo extends JpaRepository<GenerationBudgetEntity,String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from GenerationBudgetEntity b where b.id = 'global'")
    Optional<GenerationBudgetEntity> lockGlobal();
}
