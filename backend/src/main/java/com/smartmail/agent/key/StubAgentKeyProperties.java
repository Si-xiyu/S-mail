package com.smartmail.agent.key;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 开发联调用的 Key 替身配置。生产环境关闭，由 A03.2 的真实 Key 存储替换。
 */
@ConfigurationProperties(prefix = "smartmail.agent-keys.stub")
public class StubAgentKeyProperties {

    private boolean enabled;
    private List<Key> keys = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<Key> getKeys() {
        return keys;
    }

    public void setKeys(List<Key> keys) {
        this.keys = keys == null ? new ArrayList<>() : keys;
    }

    public static class Key {
        private String rawKey;
        private String keyId;
        private long userId;
        private String mailboxKind = "CONNECTED";
        private long mailboxId;
        private String mailboxEmail;
        private String sendPolicy = "FORBIDDEN";
        private boolean revoked;

        public String getRawKey() {
            return rawKey;
        }

        public void setRawKey(String rawKey) {
            this.rawKey = rawKey;
        }

        public String getKeyId() {
            return keyId;
        }

        public void setKeyId(String keyId) {
            this.keyId = keyId;
        }

        public long getUserId() {
            return userId;
        }

        public void setUserId(long userId) {
            this.userId = userId;
        }

        public String getMailboxKind() {
            return mailboxKind;
        }

        public void setMailboxKind(String mailboxKind) {
            this.mailboxKind = mailboxKind;
        }

        public long getMailboxId() {
            return mailboxId;
        }

        public void setMailboxId(long mailboxId) {
            this.mailboxId = mailboxId;
        }

        public String getMailboxEmail() {
            return mailboxEmail;
        }

        public void setMailboxEmail(String mailboxEmail) {
            this.mailboxEmail = mailboxEmail;
        }

        public String getSendPolicy() {
            return sendPolicy;
        }

        public void setSendPolicy(String sendPolicy) {
            this.sendPolicy = sendPolicy;
        }

        public boolean isRevoked() {
            return revoked;
        }

        public void setRevoked(boolean revoked) {
            this.revoked = revoked;
        }

        @Override
        public String toString() {
            return "Key[keyId=" + keyId + ", userId=" + userId + ", mailboxId=" + mailboxId
                    + ", sendPolicy=" + sendPolicy + ", revoked=" + revoked + "]";
        }
    }
}
