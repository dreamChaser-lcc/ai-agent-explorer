package com.aiexplorer.researchagent.infrastructure.experiment;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import lombok.extern.slf4j.Slf4j;

/**
 * L2 实验：三个"事务失效"场景（只记录现象，不改业务）。
 *
 * <p>启动方式：{@code -Dspring-boot.run.profiles=lite,tx-exp}
 * —— 启动时自动跑一遍，日志里看每个场景的 {@code 事务激活 = true/false}。</p>
 *
 * <p><b>判断依据</b>：{@link TransactionSynchronizationManager#isActualTransactionActive()}
 * 为 {@code true} 表示"当前线程真的在一个 Spring 事务里"。</p>
 *
 * <p><b>实验设计（关键）</b>：</p>
 * <ul>
 *   <li>A. self-invocation：本类内部 {@code this.innerTxMethod()} → 不经过代理 → false；</li>
 *   <li>B. private 方法：@Transactional 加在 private 上 → 代理拦不到 → false；</li>
 *   <li>C. 异常被吞：<b>通过 ApplicationContext.getBean 拿代理</b>调用 → 事务开启（true），
 *       但内部 try-catch 吞掉异常 → 不触发回滚（对比 A 的 false，证明"走代理才开事务"）；</li>
 *   <li>D. 对照：同样经代理调用 innerTxMethod → true（证明"同一方法，走代理就生效"）。</li>
 * </ul>
 */
@Slf4j
@Component
@Profile("tx-exp")
public class TagTransactionExperiment implements ApplicationRunner {

    private final ApplicationContext applicationContext;

    public TagTransactionExperiment(ApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
    }

    @Override
    public void run(ApplicationArguments args) {
        log.info("[L2实验] ===== 开始事务失效实验 =====");

        // A. self-invocation（this 调用）→ 不经过代理
        log.info("[实验A] 通过 this 调用 innerTxMethod（预期：事务不生效）");
        this.innerTxMethod();

        // B. private + @Transactional
        log.info("[实验B] 调用 privateTxMethod（预期：注解完全无效）");
        privateTxMethod();

        // D. 对照：经代理（getBean 拿到的才是代理对象）调用同一个方法
        log.info("[实验D] 经代理调用 innerTxMethod（预期：事务生效）");
        applicationContext.getBean(TagTransactionExperiment.class).innerTxMethod();

        // C. 异常被吞：经代理调用（事务开启），但异常被 catch 吞掉 → 不回滚
        log.info("[实验C] 经代理调用 swallowTxMethod（预期：事务开启但异常被吞→不回滚）");
        applicationContext.getBean(TagTransactionExperiment.class).swallowTxMethod();

        log.info("[L2实验] ===== 实验结束 =====");
    }

    /** 带事务的方法：走代理时生效；被 this 调用时失效。 */
    @Transactional
    public void innerTxMethod() {
        log.info("    innerTxMethod 内 事务激活 = {}", TransactionSynchronizationManager.isActualTransactionActive());
    }

    /** 事务注解加在 private 上：代理拦不到。 */
    @Transactional
    private void privateTxMethod() {
        log.info("    privateTxMethod 内 事务激活 = {}", TransactionSynchronizationManager.isActualTransactionActive());
    }

    /** 带事务的方法：内部 try-catch 吞掉异常（经代理调用时事务开启，但异常不触发回滚）。 */
    @Transactional
    public void swallowTxMethod() {
        try {
            throw new RuntimeException("故意抛出的模拟异常（会被吞掉）");
        } catch (RuntimeException e) {
            log.info("    已捕获并吞掉异常: {}", e.getMessage());
        }
        log.info("    swallowTxMethod 内 事务激活 = {}（异常被吞 → 方法正常返回 → 提交，不回滚）",
                TransactionSynchronizationManager.isActualTransactionActive());
    }
}
