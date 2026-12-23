package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.cosmetic.scm.demo.DemoDataLoader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-pif-full-records;MODE=MySQL;DB_CLOSE_DELAY=-1")
class PifFullRecordsTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void pifAndPendingCountIncludeRecordsOutsideTheLatest300() throws Exception {
        Long serum = jdbc.queryForObject("select id from item where code = 'FG-SER-001'", Long.class);
        Long cream = jdbc.queryForObject("select id from item where code = 'FG-CRM-002'", Long.class);

        // 连同示例数据一起记下精华液的全部记录，至少两条才能验证顺序。
        insertRecords(serum, 2);
        List<Long> filings = jdbc.queryForList(
                "select id from product_filing where fg_item_id = ? order by id desc", Long.class, serum);
        List<Long> docs = jdbc.queryForList(
                "select id from compliance_doc where fg_item_id = ? order by id desc", Long.class, serum);

        // 让最近 300 条全是面霜的记录，精华液的待签批资料仍应计入全库汇总。
        insertRecords(cream, 301);
        long pending = jdbc.queryForObject("select count(*) from compliance_doc where status = 'PENDING'", Long.class);
        assertThat(pending).isGreaterThan(300);

        String token = json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "qa1", "password", DemoDataLoader.DEMO_PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).get("token").asText();
        JsonNode pif = getJson("/api/plm/pif/" + serum, token);
        assertThat(ids(pif.get("filings"))).containsExactlyElementsOf(filings);
        assertThat(ids(pif.get("complianceDocs"))).containsExactlyElementsOf(docs);

        JsonNode summary = getJson("/api/compliance/summary", token);
        assertThat(summary.get("pendingDocCount").asLong()).isEqualTo(pending);
    }

    private void insertRecords(Long itemId, int count) {
        Long versionId = jdbc.queryForObject(
                "select id from formula_version where fg_item_id = ? and status = 'EFFECTIVE'", Long.class, itemId);
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(new Object[]{itemId, versionId, "PIF-" + itemId + "-" + i});
        }
        jdbc.batchUpdate("""
                insert into product_filing (fg_item_id, formula_version_id, filing_no, filing_type, status,
                                            submitted_date, created_by, created_at)
                values (?, ?, ?, 'GENERAL', 'SUBMITTED', current_date, 'qa1', current_timestamp)
                """, rows);
        jdbc.batchUpdate("""
                insert into compliance_doc (fg_item_id, formula_version_id, doc_no, doc_type, title, evaluator,
                                            doc_date, status, created_by, created_at)
                values (?, ?, ?, 'SAFETY', '安全评估', '质量部', current_date, 'PENDING', 'qa1', current_timestamp)
                """, rows);
    }

    private JsonNode getJson(String path, String token) throws Exception {
        return json.readTree(mvc.perform(get(path).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private List<Long> ids(JsonNode records) {
        List<Long> ids = new ArrayList<>();
        records.forEach(record -> ids.add(record.get("id").asLong()));
        return ids;
    }
}
