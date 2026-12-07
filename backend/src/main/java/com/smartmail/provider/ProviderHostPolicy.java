package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Deployment-owned policy for user-supplied mail endpoints. Custom IMAP/SMTP
 * hosts can otherwise be used to reach internal services from the backend
 * network. Project mail hosts are deployment configuration and are trusted.
 */
@Component
class ProviderHostPolicy {
    private final Set<String> allowedHosts;
    private final boolean allowPrivateNetworks;

    ProviderHostPolicy(@Value("${smartmail.provider.allowed-hosts:}") String allowedHosts,
                       @Value("${smartmail.provider.allow-private-networks:false}") boolean allowPrivateNetworks) {
        this.allowedHosts = Arrays.stream((allowedHosts == null ? "" : allowedHosts).split(","))
                .map(String::trim).filter(value -> !value.isBlank())
                .map(value -> value.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        this.allowPrivateNetworks = allowPrivateNetworks;
    }

    void check(ImapSmtpSettings settings) {
        if (PROJECT.equals(settings.preset())) return;
        checkHost(settings.imapHost());
        checkHost(settings.smtpHost());
    }

    private void checkHost(String host) {
        if (host == null || host.isBlank()) {
            throw new BusinessException(400, "邮箱服务器地址不能为空");
        }
        String normalized = host.trim().toLowerCase(Locale.ROOT);
        if (allowedHosts.contains(normalized) || allowPrivateNetworks) return;
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(normalized);
        } catch (UnknownHostException ex) {
            throw new BusinessException(400, "无法解析邮箱服务器地址: " + host);
        }
        for (InetAddress address : addresses) {
            if (isBlocked(address)) {
                throw new BusinessException(400, "邮箱服务器地址不允许连接: " + host);
            }
        }
    }

    private static final String PROJECT = "PROJECT";

    static boolean isBlocked(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        if (bytes.length == 4) return isBlockedIpv4(bytes, 0);
        if (bytes.length == 16) {
            if (isIpv4Mapped(bytes)) return isBlockedIpv4(bytes, 12);
            // fc00::/7 unique-local addressing.
            if ((bytes[0] & 0xfe) == 0xfc) return true;
        }
        return false;
    }

    private static boolean isIpv4Mapped(byte[] bytes) {
        for (int i = 0; i < 10; i++) if (bytes[i] != 0) return false;
        return (bytes[10] & 0xff) == 0xff && (bytes[11] & 0xff) == 0xff;
    }

    private static boolean isBlockedIpv4(byte[] bytes, int offset) {
        int first = bytes[offset] & 0xff;
        int second = bytes[offset + 1] & 0xff;
        // 100.64.0.0/10 carrier-grade NAT, sometimes routed inside hosting networks.
        if (first == 100 && second >= 64 && second <= 127) return true;
        // 0.0.0.0/8 and 198.18.0.0/15 benchmarking ranges.
        if (first == 0) return true;
        return first == 198 && (second == 18 || second == 19);
    }
}
