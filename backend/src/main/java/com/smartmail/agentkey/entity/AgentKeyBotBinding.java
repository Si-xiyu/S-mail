package com.smartmail.agentkey.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 可选的内置 Bot 绑定。仅用于归因显示，不参与权限判断，也不改变 Key 的认证身份。
 * 一张表最多保存一把 Key 的一个绑定；没有行等价于「外部使用」。
 */
@TableName("agent_key_bot_binding")
public class AgentKeyBotBinding {

    @TableId(value = "key_id", type = IdType.INPUT)
    private Long keyId;
    private String botId;
    private LocalDateTime boundAt;

    public Long getKeyId() { return keyId; }
    public void setKeyId(Long keyId) { this.keyId = keyId; }
    public String getBotId() { return botId; }
    public void setBotId(String botId) { this.botId = botId; }
    public LocalDateTime getBoundAt() { return boundAt; }
    public void setBoundAt(LocalDateTime boundAt) { this.boundAt = boundAt; }
}
