package dk.ek.gruppe2.chooseyourfate.repository;

import dk.ek.gruppe2.chooseyourfate.model.ProcessedOperation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedOperationRepository
        extends JpaRepository<ProcessedOperation, String> {

    @Modifying
    @Query(value = """
            INSERT IGNORE INTO processed_operations (operation_id)
            VALUES (:operationId)
            """, nativeQuery = true)
    int claimOperation(@Param("operationId") String operationId);
}
