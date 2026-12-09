# C1 账号级邮箱树接口

## 角色

后端实现 Agent。只改 `backend/`，不改前端。

## 目标

提供一次请求即可渲染 Core 左栏的邮箱树：每个邮箱账号、它的标准文件夹、各自的未读数。这是前端 I1 之后 I2 的前置条件。

## 上下文

- 结构要求：`docs/design/workspace-ia.md` §4、§9.3
- 现状盘点：`docs/report/workspace-redesign-wave0.md`
- 现有文件夹取值：`INBOX`、`SENT`、`DRAFTS`、`TRASH`、`JUNK`、`ARCHIVE`（字符串列 `mailbox_item.folder`）。
- 已有 Provider 映射：`GmailProvider.java:170`、`ImapSmtpProvider.java:340–354`、`NativeMailProvider.java:95`。
- 现有列表接口：`GET /api/v1/mailbox`（`MailboxController.java:37`），账号接口：`GET /api/v1/mail-accounts`。

## 范围

新增 `GET /api/v1/mailbox/tree`，返回当前用户全部邮箱账号的树：

```
{
  "accounts": [
    {
      "accountId": 12,
      "email": "someone@qq.com",
      "provider": "IMAP" | "GMAIL" | "NATIVE",
      "displayName": "QQ 邮箱",
      "unreadCount": 3,
      "folders": [
        { "key": "INBOX", "label": "收件箱", "kind": "standard", "count": 42, "unreadCount": 3 },
        { "key": "JUNK", "label": "垃圾邮件", "kind": "standard", "count": 2, "unreadCount": 0 }
      ]
    }
  ]
}
```

规则：

- 标准文件夹固定六类，顺序为收件箱、草稿、已发送、已删除、垃圾邮件、存档。
- 非标准文件夹归入 `kind: "other"`，`key` 用稳定的原始标识，`label` 保留原始名称。
- 没有内容的非标准文件夹不返回；标准文件夹即使为空也返回，便于前端保持结构稳定。
- 未读数按账号汇总，同时给出每个文件夹的未读数。
- 账号顺序稳定（建议按创建时间）。

## 不在范围

- 前端任何改动。
- 通知、Bots、审批。
- 数据库结构调整；除非现有查询无法满足，改动需在回报中说明理由。

## 约束

- 复用现有文件夹取值与 Provider 映射，不新增第二套枚举。
- 不改变 `GET /api/v1/mailbox` 等现有接口的行为。
- 查询要避免按账号逐个全表扫描；能用一次聚合就一次聚合。
- 中文标签由后端给出，前端不再维护映射表。

## 验收

1. 新增单元或集成测试：多账号、含非标准文件夹、含未读邮件三种情况。
2. `mvn -q test` 通过（或项目既有的测试命令，见 `RUNNING_GUIDE.md`）。
3. 用真实或演示数据调用接口，返回结构与上面一致；与 `GET /api/v1/mailbox?accountId=…&folder=…` 的计数一致。
4. 提交信息说明新增接口、数据来源和兼容处理。

## 回报

改动文件、接口示例、测试命令与输出、与现有接口的计数一致性证据、遗留问题。
