package com.autarkos.system;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface StorageSampleRepository extends JpaRepository<StorageSampleEntity, Long> {

    @Query(value = """
            select * from app_storage_samples
            where app_id = :appId and sampled_at >= :since
            order by sampled_at asc
            """, nativeQuery = true)
    List<StorageSampleEntity> forAppSince(@Param("appId") String appId, @Param("since") String since);

    @Modifying
    @Transactional
    @Query(value = "delete from app_storage_samples where sampled_at < :cutoff", nativeQuery = true)
    int deleteBefore(@Param("cutoff") String cutoff);
}
