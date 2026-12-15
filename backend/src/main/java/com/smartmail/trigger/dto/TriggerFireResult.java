package com.smartmail.trigger.dto;

/**
 * 一次触发的执行结果。status 取值 OK / FAILED，detail 用于界面和日志。
 */
public record TriggerFireResult(boolean ok, String status, Long sessionId, String detail) {

    public static TriggerFireResult ok(Long sessionId, String detail) {
        return new TriggerFireResult(true, "OK", sessionId, detail);
    }

    public static TriggerFireResult failed(String detail) {
        return new TriggerFireResult(false, "FAILED", null, detail);
    }
}
