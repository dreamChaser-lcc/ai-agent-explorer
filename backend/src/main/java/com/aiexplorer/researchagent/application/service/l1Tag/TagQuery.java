package com.aiexplorer.researchagent.application.service.l1Tag;

/**
 * 标签分页查询条件（L3：参数对象 Parameter Object）。
 *
 * <p><b>为什么用对象而不是 6 个裸参数：</b></p>
 * <ol>
 *   <li>调用点不用记参数顺序（offset/size 传反不会编译报错，但运行时数据错乱）；</li>
 *   <li>以后加筛选字段（如 L4 的"按创建人"）只改本对象，不改 Repository 签名；</li>
 *   <li>record = 不可变值对象（天然线程安全、自动 equals/hashCode/toString）。</li>
 * </ol>
 *
 * <p><b>字段约定</b>：</p>
 * <ul>
 *   <li>{@code offset}：Service 算好（(pageNum-1)*pageSize），SQL 只写 LIMIT/OFFSET；</li>
 *   <li>{@code sortColumn}：物理列名（create_time/name/update_time），已过白名单；</li>
 *   <li>{@code sortDir}：ASC / DESC，已过白名单；</li>
 *   <li>{@code status} / {@code keyword}：筛选条件（可空 = 不过滤）。</li>
 * </ul>
 */
public record TagQuery(
        int offset,
        int size,
        String sortColumn,
        String sortDir,
        String status,
        String keyword) {
}
