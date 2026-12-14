package cn.labmanager.security;

import java.io.Serializable;

public record CurrentUser(
        long id, String username, String displayName, String role, boolean canManageSupport,
        boolean mustChangePassword)
        implements Serializable, java.security.Principal {
    public CurrentUser(long id, String username, String displayName, String role, boolean canManageSupport) {
        this(id, username, displayName, role, canManageSupport, false);
    }

    @Override
    public String getName() {
        return username;
    }
}
