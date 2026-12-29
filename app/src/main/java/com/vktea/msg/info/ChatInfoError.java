package com.vktea.msg.info;

/** Safe classification only: no response body, URL, credential or nested transport exception. */
public final class ChatInfoError extends Exception {
    public enum Kind { AUTH, ACCESS, RATE_LIMITED, NETWORK, HTTP, MALFORMED, API }

    /** Чем VK объяснил отказ при приглашении в беседу. */
    public enum Hint { NONE, ALREADY_IN, ALREADY_LEFT }

    public final Kind kind;
    /** Код ошибки VK, если отказ пришёл от API (942, 944, 15 ...), иначе 0. */
    public final int apiCode;
    public final int httpStatus;
    public final Hint hint;

    public ChatInfoError(Kind kind) { this(kind, 0, 0, Hint.NONE); }

    public ChatInfoError(Kind kind, int apiCode, int httpStatus) { this(kind, apiCode, httpStatus, Hint.NONE); }

    public ChatInfoError(Kind kind, int apiCode, int httpStatus, Hint hint) {
        super("Chat info request failed: " + kind.name());
        this.kind = kind;
        this.apiCode = apiCode;
        this.httpStatus = httpStatus;
        this.hint = hint == null ? Hint.NONE : hint;
    }
}
