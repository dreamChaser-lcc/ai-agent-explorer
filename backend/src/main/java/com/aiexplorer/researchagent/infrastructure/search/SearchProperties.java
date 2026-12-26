package com.aiexplorer.researchagent.infrastructure.search;

import org.springframework.boot.context.properties.ConfigurationProperties;

import lombok.Getter;
import lombok.Setter;

/**
 * A6 Elasticsearch 搜索与同步配置属性。
 *
 * <p>默认 {@code enabled=false}，确保未启动 ES 容器的本地开发与单元测试零报错、零侵入；
 * 开启 {@code app.search.enabled=true}（或环境变量 {@code APP_SEARCH_ENABLED=true}）后，
 * 自动激活 Kafka -> ES 实时增量同步消费者与全文检索接口。</p>
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "app.search")
public class SearchProperties {

    /** 是否启用 Elasticsearch 深度搜索与 Kafka 双写同步（默认关闭）。 */
    private boolean enabled = false;

    /** Elasticsearch HTTP 访问地址（本地 Docker 默认 http://localhost:9200）。 */
    private String baseUrl = "http://localhost:9200";

    /** 标签搜索索引名。 */
    private String tagIndex = "research_tags";

    /** 连接超时毫秒数。 */
    private int connectTimeoutMs = 3000;

    /** 读超时毫秒数。 */
    private int readTimeoutMs = 5000;
}
