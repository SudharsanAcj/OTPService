package com.org.otp.security;

import com.org.otp.model.entity.Tenant;

/**
 * Keys used to store/retrieve tenant and request metadata
 * in ServerWebExchange attributes.
 */
public final class TenantContext {

    public static final String TENANT_ATTR       = "OTP_TENANT";
    public static final String REQUEST_ID_ATTR   = "OTP_REQUEST_ID";
    public static final String CLIENT_IP_ATTR    = "OTP_CLIENT_IP";

    private TenantContext() {}

    public static Tenant getTenant(org.springframework.web.server.ServerWebExchange exchange) {
        return (Tenant) exchange.getAttributes().get(TENANT_ATTR);
    }

    public static String getRequestId(org.springframework.web.server.ServerWebExchange exchange) {
        return (String) exchange.getAttributes().get(REQUEST_ID_ATTR);
    }

    public static String getClientIp(org.springframework.web.server.ServerWebExchange exchange) {
        return (String) exchange.getAttributes().get(CLIENT_IP_ATTR);
    }
}
