package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;

/**
 * Provider 提交结果异常。NOT_SUBMITTED 表示确认尚未交给上游，
 * UNKNOWN 表示已经发起提交但无法确认上游是否接收。
 */
public class MailSendException extends BusinessException {

    public enum Outcome {
        NOT_SUBMITTED,
        UNKNOWN
    }

    private final Outcome outcome;

    public MailSendException(Outcome outcome, String message) {
        this(outcome, message, null);
    }

    public MailSendException(Outcome outcome, String message, Throwable cause) {
        super(400, message);
        this.outcome = outcome;
        if (cause != null) {
            initCause(cause);
        }
    }

    public Outcome getOutcome() {
        return outcome;
    }
}
