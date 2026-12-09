package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.net.Inet6Address;
import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProviderHostPolicyTest {
    private final ProviderHostPolicy policy = new ProviderHostPolicy("", false);

    @Test
    void blocksLoopbackPrivateLinkLocalAndCarrierGradeNatTargets() {
        assertBlocked("127.0.0.1");
        assertBlocked("10.1.2.3");
        assertBlocked("172.16.0.1");
        assertBlocked("192.168.1.1");
        assertBlocked("169.254.169.254");
        assertBlocked("100.64.0.1");
        assertBlocked("0.0.0.0");
        assertBlocked("::1");
        assertBlocked("fc00::1");
    }

    @Test
    void blocksIpv4MappedIpv6PrivateRanges() throws Exception {
        assertThat(ProviderHostPolicy.isBlocked(mapped(127, 0, 0, 1))).isTrue();
        assertThat(ProviderHostPolicy.isBlocked(mapped(10, 1, 2, 3))).isTrue();
        assertThat(ProviderHostPolicy.isBlocked(mapped(172, 16, 0, 1))).isTrue();
        assertThat(ProviderHostPolicy.isBlocked(mapped(192, 168, 1, 1))).isTrue();
        assertThat(ProviderHostPolicy.isBlocked(mapped(169, 254, 169, 254))).isTrue();
        assertThat(ProviderHostPolicy.isBlocked(mapped(100, 64, 0, 1))).isTrue();
        assertThat(ProviderHostPolicy.isBlocked(mapped(8, 8, 8, 8))).isFalse();
    }

    @Test
    void allowsPublicAddressesAndTrustedProjectMail() {
        assertThatCode(() -> policy.check(settings("CUSTOM", "8.8.8.8", "1.1.1.1")))
                .doesNotThrowAnyException();
        assertThatCode(() -> policy.check(settings("PROJECT", "10.1.2.3", "192.168.1.1")))
                .doesNotThrowAnyException();
        assertThatCode(() -> policy.check(settings("QQ", "imap.qq.com", "smtp.qq.com")))
                .doesNotThrowAnyException();
    }

    @Test
    void blocksPrivateOverrideEvenUnderQqPreset() {
        assertThatThrownBy(() -> policy.check(settings("QQ", "127.0.0.1", "smtp.qq.com")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许");
        assertBlocked("198.18.0.18");
    }

    @Test
    void explicitAllowlistAndPrivateOptInBypassAddressCheck() {
        assertThatCode(() -> new ProviderHostPolicy("internal.mail.example", false)
                .check(settings("CUSTOM", "internal.mail.example", "internal.mail.example")))
                .doesNotThrowAnyException();
        assertThatCode(() -> new ProviderHostPolicy("", true)
                .check(settings("CUSTOM", "10.1.2.3", "192.168.1.1")))
                .doesNotThrowAnyException();
    }

    @Test
    void invalidOrUnresolvableHostIsRejected() {
        assertThatThrownBy(() -> policy.check(settings("CUSTOM", "", "smtp.example.net")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> policy.check(settings("CUSTOM", "does-not-exist.invalid", "smtp.example.net")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无法解析");
    }

    private void assertBlocked(String host) {
        assertThatThrownBy(() -> policy.check(settings("CUSTOM", host, host)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不允许");
    }

    private InetAddress mapped(int a, int b, int c, int d) throws Exception {
        byte[] bytes = new byte[16];
        bytes[10] = (byte) 0xff;
        bytes[11] = (byte) 0xff;
        bytes[12] = (byte) a;
        bytes[13] = (byte) b;
        bytes[14] = (byte) c;
        bytes[15] = (byte) d;
        return Inet6Address.getByAddress(null, bytes, -1);
    }

    private ImapSmtpSettings settings(String preset, String imap, String smtp) {
        return new ImapSmtpSettings(preset, imap, 993, "SSL", smtp, 465, "SSL");
    }
}
