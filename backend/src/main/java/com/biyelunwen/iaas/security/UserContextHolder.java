package com.biyelunwen.iaas.security;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;

public final class UserContextHolder {

    private static final ThreadLocal<UserSession> HOLDER = new ThreadLocal<>();

    private UserContextHolder() {
    }

    public static void set(UserSession session) {
        HOLDER.set(session);
    }

    public static UserSession get() {
        return HOLDER.get();
    }

    public static UserSession requireCurrentUser() {
        UserSession session = HOLDER.get();
        if (session == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return session;
    }

    public static void clear() {
        HOLDER.remove();
    }
}
