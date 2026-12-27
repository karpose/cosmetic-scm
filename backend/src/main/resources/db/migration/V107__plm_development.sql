CREATE TABLE npd_work (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 project_id BIGINT NOT NULL,
 kind VARCHAR(16) NOT NULL,
 title VARCHAR(180) NOT NULL,
 owner_name VARCHAR(80),
 start_on DATE,
 due_on DATE,
 trial_id BIGINT,
 spec_project_id BIGINT,
 amount DECIMAL(16,2),
 state VARCHAR(16) NOT NULL,
 created_by VARCHAR(64) NOT NULL,
 created_at DATETIME NOT NULL,
 decision_note VARCHAR(500),
 decided_by VARCHAR(64),
 decided_at DATETIME,
 FOREIGN KEY (project_id) REFERENCES npd_project(id),
 FOREIGN KEY (spec_project_id) REFERENCES npd_project(id),
 FOREIGN KEY (trial_id) REFERENCES npd_trial(id)
);
CREATE INDEX idx_work_project ON npd_work(project_id, state);
CREATE TABLE npd_launch_record (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 project_id BIGINT NOT NULL,
 action_name VARCHAR(20) NOT NULL,
 evidence TEXT NOT NULL,
 signed_by VARCHAR(64) NOT NULL,
 signed_at DATETIME NOT NULL,
 FOREIGN KEY (project_id) REFERENCES npd_project(id)
);
CREATE TABLE plm_policy (
 policy_code VARCHAR(48) PRIMARY KEY,
 request_id VARCHAR(36),
 enforced BOOLEAN NOT NULL,
 proposed BOOLEAN,
 reason VARCHAR(500),
 proposed_by VARCHAR(64),
 proposed_at DATETIME,
 reviewed_by VARCHAR(64),
 reviewed_at DATETIME,
 outcome VARCHAR(16)
);
INSERT INTO plm_policy(policy_code,enforced) VALUES
 ('CHANGE_FOR_FORMULA',false),('CHANGE_FOR_ARTWORK',false),('CHANGE_FOR_PROCESS',false),
 ('COMPLIANCE_REQUIRE_DOCS',false),('CONSISTENCY_REQUIRE_REVIEW',false),('FILING_REQUIRE_FACTS',false);
ALTER TABLE product_standard ADD COLUMN change_id BIGINT;
ALTER TABLE product_standard ADD CONSTRAINT fk_standard_change FOREIGN KEY (change_id) REFERENCES change_request(id);
