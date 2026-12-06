package com.smartmail.common.config;

import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.service.MailAccountService;
import com.smartmail.ai.entity.MailAiResult;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.analysis.entity.AiAnalysisTask;
import com.smartmail.analysis.mapper.AiAnalysisTaskMapper;
import com.smartmail.attachment.config.AttachmentStorageConfig;
import com.smartmail.attachment.entity.MailAttachment;
import com.smartmail.attachment.mapper.MailAttachmentMapper;
import com.smartmail.category.entity.MailCategory;
import com.smartmail.category.mapper.MailCategoryMapper;
import com.smartmail.category.service.CategoryService;
import com.smartmail.common.util.JsonUtil;
import com.smartmail.mail.entity.MailMessage;
import com.smartmail.mail.entity.MailRecipient;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.user.entity.SysUser;
import com.smartmail.user.mapper.SysUserMapper;
import com.smartmail.user.service.UserSettingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Component
@Profile("dev")
@ConditionalOnProperty(name = "smartmail.demo-seed.enabled", havingValue = "true", matchIfMissing = true)
public class DemoDataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoDataInitializer.class);

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final UserSettingService settingService;
    private final CategoryService categoryService;
    private final MailCategoryMapper categoryMapper;
    private final MailMessageMapper mailMapper;
    private final MailRecipientMapper recipientMapper;
    private final MailboxItemMapper mailboxMapper;
    private final MailAttachmentMapper attachmentMapper;
    private final MailAiResultMapper aiResultMapper;
    private final AiAnalysisTaskMapper taskMapper;
    private final AttachmentStorageConfig storageConfig;
    private final MailAccountService mailAccountService;

    public DemoDataInitializer(
            SysUserMapper userMapper,
            PasswordEncoder passwordEncoder,
            UserSettingService settingService,
            CategoryService categoryService,
            MailCategoryMapper categoryMapper,
            MailMessageMapper mailMapper,
            MailRecipientMapper recipientMapper,
            MailboxItemMapper mailboxMapper,
            MailAttachmentMapper attachmentMapper,
            MailAiResultMapper aiResultMapper,
            AiAnalysisTaskMapper taskMapper,
            AttachmentStorageConfig storageConfig,
            MailAccountService mailAccountService
    ) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.settingService = settingService;
        this.categoryService = categoryService;
        this.categoryMapper = categoryMapper;
        this.mailMapper = mailMapper;
        this.recipientMapper = recipientMapper;
        this.mailboxMapper = mailboxMapper;
        this.attachmentMapper = attachmentMapper;
        this.aiResultMapper = aiResultMapper;
        this.taskMapper = taskMapper;
        this.storageConfig = storageConfig;
        this.mailAccountService = mailAccountService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (userMapper.findByEmail("demo@smartmail.local") != null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();

        SysUser demo = createUser("demo@smartmail.local", "李明轩", now.minusDays(5));
        SysUser teacher = createUser("teacher@smartmail.local", "张教授", now.minusDays(5));
        SysUser alice = createUser("alice@smartmail.local", "Alice", now.minusDays(5));

        MailAccount demoPrimary = mailAccountService.createSeedAccount(demo.getId(), "demo@smartmail.local", "个人主邮箱", true);
        MailAccount demoWork = mailAccountService.createSeedAccount(demo.getId(), "demo-work@smartmail.local", "课程项目邮箱", false);
        MailAccount teacherAccount = mailAccountService.createSeedAccount(teacher.getId(), "teacher@smartmail.local", "张教授", true);
        MailAccount aliceAccount = mailAccountService.createSeedAccount(alice.getId(), "alice@smartmail.local", "Alice", true);

        MailCategory courseCat = createCategory(demo.getId(), "课程", "#4f46e5", 2);
        MailCategory projectCat = createCategory(demo.getId(), "项目", "#0ea5e9", 3);
        MailCategory meetingCat = createCategory(demo.getId(), "会议", "#10b981", 4);
        MailCategory junkCat = categoryService.findDefaultCategory(demo.getId(), CategoryService.DEFAULT_JUNK);
        MailCategory otherCat = categoryService.findDefaultCategory(demo.getId(), CategoryService.DEFAULT_OTHER);

        // 1. 紧急课程作业邮件（落入 demo 主邮箱，带真实本地附件 + 预设 AI 分析）
        MailMessage m1 = createMail(
                teacherAccount,
                "【紧急】软件体系结构实训中期答辩与报告提交",
                "各位同学：\n请各组务必在明天下午 17:00 前提交实训中期进度报告，并准备 5 分钟系统演示。\n报告需包含架构图、数据库设计、前后端联调截图及 AI 插件方案，请查看附件模板。",
                "<p>各位同学：</p><p>请各组务必在<strong>明天下午 17:00 前</strong>提交实训中期进度报告，并准备 5 分钟系统演示。</p><ul><li>系统架构图与模块边界</li><li>数据库 ER 与正文附件分离设计</li><li>AI 插件可开关与降级方案</li></ul>",
                true, null, null, now.minusHours(3)
        );
        addRecipient(m1.getId(), demoPrimary, "TO");
        createSampleAttachment(m1.getId(), teacher.getId(), "实训中期答辩模板.txt",
                "SmartMail 实训中期汇报模板\n1. 背景与目标\n2. 三服务系统架构\n3. 核心功能演示清单\n");
        createMailboxItem(teacherAccount, m1.getId(), "SENT", true, false, "NORMAL", now.minusHours(3));
        MailboxItem demoItem1 = createMailboxItem(demoPrimary, m1.getId(), "INBOX", false, true, "URGENT", now.minusHours(3));
        categoryService.assignCategoryForUser(m1.getId(), demo.getId(), courseCat.getId(), "AI");
        saveAnalysis(demoItem1, m1.getId(), demo.getId(), demoPrimary.getId(), Map.of(
                "status", "SUCCEEDED",
                "summary", List.of("明天下午 17:00 前提交实训中期进度报告。", "需准备 5 分钟系统演示，涵盖架构、数据库与 AI 插件。"),
                "category", Map.of("id", courseCat.getId(), "name", courseCat.getName()),
                "junk", false,
                "priority", "URGENT",
                "priorityScore", 92,
                "riskLevel", "LOW",
                "riskHints", List.of()
        ));

        // 2 & 3 & 4. 多轮对话线程：项目联调沟通（落入 demo-work@smartmail.local 课程项目邮箱）
        MailMessage m2 = createMail(
                aliceAccount,
                "SmartMail 前后端接口联调进度同步",
                "明轩你好，Workspace 聚合视图与当前邮件 Agent 对话框已经开始联调，附件下载中文文件名的问题后端也准备一起验证。今天方便一起过一遍测试用例吗？",
                null, false, null, null, now.minusDays(1).minusHours(4)
        );
        m2.setThreadId(m2.getId());
        mailMapper.updateById(m2);
        addRecipient(m2.getId(), demoWork, "TO");
        createMailboxItem(aliceAccount, m2.getId(), "SENT", true, false, "NORMAL", now.minusDays(1).minusHours(4));
        createMailboxItem(demoWork, m2.getId(), "INBOX", true, false, "HIGH", now.minusDays(1).minusHours(4));

        MailMessage m3 = createMail(
                demoWork,
                "Re: SmartMail 前后端接口联调进度同步",
                "好的没问题！我已经把后端 Swagger 文档和 Agent 双轨降级补齐了，下午 15:00 我们在会议室直接跑三服务全链路测试。",
                null, false, m2.getThreadId(), m2.getId(), now.minusDays(1).minusHours(2)
        );
        addRecipient(m3.getId(), aliceAccount, "TO");
        createMailboxItem(demoWork, m3.getId(), "SENT", true, false, "NORMAL", now.minusDays(1).minusHours(2));
        MailboxItem aliceItem3 = createMailboxItem(aliceAccount, m3.getId(), "INBOX", false, false, "HIGH", now.minusDays(1).minusHours(2));
        saveAnalysis(aliceItem3, m3.getId(), alice.getId(), aliceAccount.getId(), Map.of(
                "status", "SUCCEEDED",
                "summary", List.of("下午 15:00 在会议室进行三服务全链路测试。", "后端 Swagger 文档与 Agent 双轨降级已补齐。"),
                "category", Map.of("id", otherCat.getId(), "name", otherCat.getName()),
                "junk", false,
                "priority", "HIGH",
                "priorityScore", 76,
                "riskLevel", "LOW",
                "riskHints", List.of()
        ));

        MailMessage m4 = createMail(
                aliceAccount,
                "Re: SmartMail 前后端接口联调进度同步",
                "收到！我已确认会议室预约成功，15:00 准时开始，重点验证中文附件下载、AI 开关切换和 Agent 动作确认卡片。",
                null, false, m2.getThreadId(), m3.getId(), now.minusHours(5)
        );
        addRecipient(m4.getId(), demoWork, "TO");
        createMailboxItem(aliceAccount, m4.getId(), "SENT", true, false, "NORMAL", now.minusHours(5));
        MailboxItem demoItem4 = createMailboxItem(demoWork, m4.getId(), "INBOX", false, false, "HIGH", now.minusHours(5));
        categoryService.assignCategoryForUser(m4.getId(), demo.getId(), projectCat.getId(), "AI");
        saveAnalysis(demoItem4, m4.getId(), demo.getId(), demoWork.getId(), Map.of(
                "status", "SUCCEEDED",
                "summary", List.of("15:00 在会议室进行联合测试。", "重点验证中文附件下载、AI 开关与 Agent 确认卡片。"),
                "category", Map.of("id", projectCat.getId(), "name", projectCat.getName()),
                "junk", false,
                "priority", "HIGH",
                "priorityScore", 80,
                "riskLevel", "LOW",
                "riskHints", List.of()
        ));

        // 4. 会议邀请邮件（落入 demo-work@smartmail.local）
        MailMessage m5 = createMail(
                teacherAccount,
                "周五系统架构代码评审会议议程",
                "请各小组长本周五上午 10:00 参加代码质量与架构评审会议，重点讨论数据库隔离设计、接口鉴权与异常降级策略。",
                null, false, null, null, now.minusHours(8)
        );
        addRecipient(m5.getId(), demoWork, "TO");
        addRecipient(m5.getId(), aliceAccount, "CC");
        createMailboxItem(teacherAccount, m5.getId(), "SENT", true, false, "NORMAL", now.minusHours(8));
        MailboxItem demoItem5 = createMailboxItem(demoWork, m5.getId(), "INBOX", true, true, "HIGH", now.minusHours(8));
        categoryService.assignCategoryForUser(m5.getId(), demo.getId(), meetingCat.getId(), "AI");
        saveAnalysis(demoItem5, m5.getId(), demo.getId(), demoWork.getId(), Map.of(
                "status", "SUCCEEDED",
                "summary", List.of("本周五上午 10:00 参加代码质量与架构评审会议。", "重点讨论数据库隔离、接口鉴权与异常降级。"),
                "category", Map.of("id", meetingCat.getId(), "name", meetingCat.getName()),
                "junk", false,
                "priority", "HIGH",
                "priorityScore", 74,
                "riskLevel", "LOW",
                "riskHints", List.of()
        ));

        // 5. 高风险疑似钓鱼邮件（落入 demo 主邮箱 INBOX 展示风险警示）
        MailMessage m6 = createMail(
                "security@verify-account-notice.xyz",
                "安全警告：您的邮箱账户异常，请立即验证",
                "系统检测到您的账号密码即将过期，请点击链接 https://verify-account-notice.xyz/login 立即登录并输入验证码与密码以解除账户冻结。",
                null, false, null, null, now.minusHours(2)
        );
        addRecipient(m6.getId(), demoPrimary, "TO");
        MailboxItem demoItem6 = createMailboxItem(demoPrimary, m6.getId(), "INBOX", false, false, "LOW", now.minusHours(2));
        categoryService.assignCategoryForUser(m6.getId(), demo.getId(), otherCat.getId(), "AI");
        saveAnalysis(demoItem6, m6.getId(), demo.getId(), demoPrimary.getId(), Map.of(
                "status", "SUCCEEDED",
                "summary", List.of("发件人声称账号异常并要求立即登录输入密码和验证码。"),
                "category", Map.of("id", otherCat.getId(), "name", otherCat.getName()),
                "junk", false,
                "priority", "LOW",
                "priorityScore", 25,
                "riskLevel", "HIGH",
                "riskHints", List.of(
                        "正文包含外部链接，打开前请核实链接域名。",
                        "发件人域名可疑，请核实发件人身份。",
                        "疑似钓鱼：要求验证账户或身份信息。"
                )
        ));

        // 6. 促销垃圾邮件（归入 demo 主邮箱 JUNK）
        MailMessage m7 = createMail(
                "promo@discount-deals.top",
                "恭喜中奖！限时免费领取 500 元优惠券",
                "周年大促秒杀特价！点击退订或立即领取免费现金红包与低息贷款折扣券，限时优惠错过不再。",
                null, false, null, null, now.minusDays(2)
        );
        addRecipient(m7.getId(), demoPrimary, "TO");
        MailboxItem demoItem7 = createMailboxItem(demoPrimary, m7.getId(), "JUNK", false, false, "LOW", now.minusDays(2));
        if (junkCat != null) {
            categoryService.assignCategoryForUser(m7.getId(), demo.getId(), junkCat.getId(), "AI");
        }
        saveAnalysis(demoItem7, m7.getId(), demo.getId(), demoPrimary.getId(), Map.of(
                "status", "SUCCEEDED",
                "summary", List.of("包含中奖、限时免费、优惠券与低息贷款等典型垃圾促销信息。"),
                "category", Map.of("id", junkCat != null ? junkCat.getId() : null, "name", CategoryService.DEFAULT_JUNK),
                "junk", true,
                "priority", "LOW",
                "priorityScore", 10,
                "riskLevel", "HIGH",
                "riskHints", List.of("包含广告或促销内容。", "发件人域名可疑，请核实发件人身份。")
        ));

        log.info("Seeded SmartMail demo accounts (demo: [demo@smartmail.local, demo-work@smartmail.local] / teacher@smartmail.local / alice@smartmail.local, password: Password123!)");
    }

    private SysUser createUser(String email, String username, LocalDateTime createdAt) {
        SysUser user = new SysUser();
        user.setEmail(email);
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode("Password123!"));
        user.setStatus("ACTIVE");
        user.setCreatedAt(createdAt);
        user.setUpdatedAt(createdAt);
        userMapper.insert(user);
        settingService.ensure(user.getId());
        categoryService.ensureDefaultCategories(user.getId());
        return user;
    }

    private MailCategory createCategory(Long userId, String name, String color, int sortOrder) {
        MailCategory cat = new MailCategory();
        cat.setUserId(userId);
        cat.setName(name);
        cat.setColor(color);
        cat.setSortOrder(sortOrder);
        cat.setCreatedAt(LocalDateTime.now());
        cat.setUpdatedAt(LocalDateTime.now());
        categoryMapper.insert(cat);
        return cat;
    }

    private MailMessage createMail(
            MailAccount senderAccount,
            String subject,
            String contentText,
            String contentHtml,
            boolean hasAttachment,
            Long threadId,
            Long parentMailId,
            LocalDateTime sentAt
    ) {
        return createMail(senderAccount.getId(), senderAccount.getUserId(), senderAccount.getEmailAddress(),
                subject, contentText, contentHtml, hasAttachment, threadId, parentMailId, sentAt);
    }

    private MailMessage createMail(
            String senderEmail,
            String subject,
            String contentText,
            String contentHtml,
            boolean hasAttachment,
            Long threadId,
            Long parentMailId,
            LocalDateTime sentAt
    ) {
        return createMail(null, null, senderEmail, subject, contentText, contentHtml, hasAttachment, threadId, parentMailId, sentAt);
    }

    private MailMessage createMail(
            Long accountId,
            Long senderId,
            String senderEmail,
            String subject,
            String contentText,
            String contentHtml,
            boolean hasAttachment,
            Long threadId,
            Long parentMailId,
            LocalDateTime sentAt
    ) {
        String messageNo = "SM-DEMO-" + System.nanoTime();
        MailMessage msg = new MailMessage();
        msg.setMessageNo(messageNo);
        msg.setAccountId(accountId);
        msg.setProviderType("SMARTMAIL");
        msg.setProviderMessageId(messageNo);
        msg.setSenderId(senderId);
        msg.setSenderEmail(senderEmail);
        msg.setSubject(subject);
        msg.setContentText(contentText);
        msg.setContentHtml(contentHtml);
        msg.setHasAttachment(hasAttachment);
        msg.setThreadId(threadId);
        msg.setParentMailId(parentMailId);
        msg.setDeliveryStatus("DELIVERED");
        msg.setCacheStatus("FULL");
        msg.setSentAt(sentAt);
        msg.setCreatedAt(sentAt);
        mailMapper.insert(msg);
        return msg;
    }

    private void addRecipient(Long mailId, MailAccount recipientAccount, String type) {
        MailRecipient r = new MailRecipient();
        r.setMailId(mailId);
        r.setRecipientId(recipientAccount.getUserId());
        r.setRecipientEmail(recipientAccount.getEmailAddress());
        r.setRecipientType(type);
        r.setDeliveryStatus("DELIVERED");
        r.setCreatedAt(LocalDateTime.now());
        recipientMapper.insert(r);
    }

    private MailboxItem createMailboxItem(
            MailAccount account,
            Long mailId,
            String folder,
            boolean read,
            boolean starred,
            String priority,
            LocalDateTime receivedAt
    ) {
        MailboxItem item = new MailboxItem();
        item.setUserId(account.getUserId());
        item.setAccountId(account.getId());
        item.setMailId(mailId);
        item.setProviderMessageId("demo-" + account.getId() + "-" + mailId + "-" + folder);
        item.setSyncStatus("SYNCED");
        item.setFolder(folder);
        item.setReadFlag(read);
        item.setStarFlag(starred);
        item.setDeletedFlag(false);
        item.setPriority(priority);
        item.setReceivedAt(receivedAt);
        item.setUpdatedAt(receivedAt);
        mailboxMapper.insert(item);
        return item;
    }

    private void createSampleAttachment(Long mailId, Long uploaderId, String filename, String body) {
        try {
            Path dest = storageConfig.getStoragePath().resolve("demo-template-" + mailId + ".txt");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            Files.write(dest, bytes);
            MailAttachment att = new MailAttachment();
            att.setMailId(mailId);
            att.setUploaderId(uploaderId);
            att.setOriginalName(filename);
            att.setStoragePath(dest.toString());
            att.setMimeType("text/plain;charset=UTF-8");
            att.setFileSize((long) bytes.length);
            att.setCreatedAt(LocalDateTime.now());
            attachmentMapper.insert(att);
        } catch (IOException ex) {
            log.warn("Failed to create demo attachment file", ex);
        }
    }

    private void saveAnalysis(MailboxItem item, Long mailId, Long userId, Long accountId, Map<String, Object> payload) {
        MailAiResult result = new MailAiResult();
        result.setMailId(mailId);
        result.setUserId(userId);
        result.setAccountId(accountId);
        result.setResultType("ANALYSIS");
        result.setResultJson(JsonUtil.toJson(payload));
        result.setStatus("SUCCEEDED");
        result.setCreatedAt(LocalDateTime.now());
        result.setUpdatedAt(LocalDateTime.now());
        aiResultMapper.insert(result);

        AiAnalysisTask task = new AiAnalysisTask();
        task.setItemId(item.getId());
        task.setMailId(mailId);
        task.setUserId(userId);
        task.setAccountId(accountId);
        task.setTaskType("FULL_ANALYSIS");
        task.setStatus("SUCCEEDED");
        task.setRetryCount(0);
        task.setCreatedAt(LocalDateTime.now());
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.insert(task);
    }
}
