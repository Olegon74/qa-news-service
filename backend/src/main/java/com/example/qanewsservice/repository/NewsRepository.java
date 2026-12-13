package com.example.qanewsservice.repository;

import com.example.qanewsservice.model.News;
import com.example.qanewsservice.model.NewsStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NewsRepository extends JpaRepository<News, Long> {

    List<News> findByStatus(NewsStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from News n where n.id = :id")
    Optional<News> findByIdForUpdate(@Param("id") Long id);
}
