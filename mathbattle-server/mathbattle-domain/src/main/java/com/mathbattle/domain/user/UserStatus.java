package com.mathbattle.domain.user;

public enum UserStatus {
    NORMAL(0),
    SHADOW_BANNED(1),
    BANNED(2);

    private final int code;

    UserStatus(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static UserStatus fromCode(int code) {
        for (UserStatus value : values()) {
            if (value.code == code) {
                return value;
            }
        }
        return NORMAL;
    }
}
