package com.cosmetic.scm.qms;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "backup_drill")
@Getter
@Setter
public class BackupDrill extends ManagementRecord {
    private String backupRef;
    private String restoreEnv;
    private String checksDone;
    private boolean successful;
    private Integer durationMinutes;
    private String performedBy;
}
