package com.mentorlens.auth;

import com.mentorlens.ai.AiProvider;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByEmail(String email);

    /** Holds the row until the transaction ends, so one student's submits take turns. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(UUID id);

    @Transactional
    @Modifying
    @Query("update User u set u.aiModel = :model where u.id = :id and u.aiProvider = :provider")
    void saveAiModel(UUID id, AiProvider provider, String model);
}
