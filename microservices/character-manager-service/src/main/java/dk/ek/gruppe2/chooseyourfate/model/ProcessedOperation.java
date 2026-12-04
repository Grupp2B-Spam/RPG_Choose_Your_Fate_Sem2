package dk.ek.gruppe2.chooseyourfate.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "processed_operations")
public class ProcessedOperation {

    @Id
    @Column(name = "operation_id", length = 36)
    private String operationId;

    protected ProcessedOperation() {
    }
}
