package com.libo.inventory.submission.repository;

import com.libo.inventory.submission.entity.Notification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.util.Optional;

import java.util.UUID;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {
    long countByEmployeeIdAndReadAtIsNull(Long employeeId);

    // 只更新未读行，已读通知的首次阅读时间会保留。
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Notification n set n.readAt = :readAt where n.employeeId = :employeeId and n.readAt is null and n.createdAt <= :readAt")
    int markAllUnreadAsRead(@Param("employeeId") Long employeeId, @Param("readAt") Instant readAt);

    void deleteBySubmissionId(UUID submissionId);
    Page<Notification> findByEmployeeId(Long employeeId, Pageable pageable);
    Page<Notification> findByEmployeeIdAndReadAtIsNull(Long employeeId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Notification> findByIdAndEmployeeId(UUID id, Long employeeId);
}
