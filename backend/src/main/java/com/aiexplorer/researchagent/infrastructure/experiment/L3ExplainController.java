package com.aiexplorer.researchagent.infrastructure.experiment;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * L3 实验：EXPLAIN 查看执行计划（只读展示，固定 SQL，不接受外部输入）。
 *
 * <p><b>三条 SQL 覆盖</b>：</p>
 * <ol>
 *   <li>标签筛选 + 排序 + 分页（status + LIKE + ORDER BY + LIMIT）——看是否走索引；</li>
 *   <li>task_tag 按 tag_id 查——看 idx_task_tag_tag_id 是否命中；</li>
 *   <li>task_tag JOIN research_task——看驱动表与 JOIN 方式。</li>
 * </ol>
 *
 * <p>★ 安全说明：SQL 全部写死（无用户输入），只用于学习观察执行计划。</p>
 */
@RestController
@RequestMapping("/api/demo")
public class L3ExplainController {

    private final JdbcTemplate jdbcTemplate;

    public L3ExplainController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 返回三条 SQL 的 EXPLAIN 计划（H2 的 PLAN 列）。 */
    @GetMapping("/explain")
    public List<Map<String, Object>> explain() {
        String placeholderUuid = "00000000-0000-0000-0000-000000000000";
        List<String> statements = List.of(
                "EXPLAIN SELECT id, name, description, status, create_time, update_time "
                        + "FROM l1_tag WHERE status = 'ACTIVE' AND name LIKE '%数%' "
                        + "ORDER BY create_time DESC LIMIT 10",
                "EXPLAIN SELECT task_id, tag_id FROM task_tag WHERE tag_id = '" + placeholderUuid + "'",
                "EXPLAIN SELECT t.id, t.task_no, t.title FROM task_tag tt "
                        + "JOIN research_task t ON t.id = tt.task_id WHERE tt.tag_id = '" + placeholderUuid + "'");
        return statements.stream()
                .map(sql -> Map.<String, Object>of("sql", sql, "plan", jdbcTemplate.queryForList(sql)))
                .toList();
    }
}
