package com.xiaozhaios.agent.tool;

/**
 * 写入工具执行结束但「产物核验不通过」时抛出。
 * 与普通业务异常区分：写操作可能已落库，但重读校验不通过 → 步骤判 FAILED（VERIFICATION_FAILED）。
 */
public class ToolVerificationException extends RuntimeException {

    public ToolVerificationException(String message) {
        super(message);
    }
}
