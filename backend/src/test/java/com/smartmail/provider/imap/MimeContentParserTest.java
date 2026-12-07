package com.smartmail.provider.imap;

import jakarta.activation.DataHandler;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.internet.MimeUtility;
import jakarta.mail.util.ByteArrayDataSource;
import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class MimeContentParserTest {

    @Test
    void parsesChineseMultipartHtmlTextAndAttachments() throws Exception {
        Session session = Session.getInstance(new Properties());
        MimeMessage msg = new MimeMessage(session);
        msg.setHeader("Message-ID", "<demo-msg-1@example.com>");
        msg.setHeader("In-Reply-To", "<parent-0@example.com>");
        msg.setHeader("References", "<root-0@example.com> <parent-0@example.com>");
        msg.setFrom(new InternetAddress("sender@example.com", "张老师", StandardCharsets.UTF_8.name()));
        msg.addRecipient(jakarta.mail.Message.RecipientType.TO, new InternetAddress("student@example.com"));
        msg.setSubject(MimeUtility.encodeText("软件体系结构实验通知", StandardCharsets.UTF_8.name(), "B"));

        MimeMultipart mixed = new MimeMultipart("mixed");

        MimeBodyPart altPart = new MimeBodyPart();
        MimeMultipart alt = new MimeMultipart("alternative");
        MimeBodyPart plain = new MimeBodyPart();
        plain.setText("请按时提交实验报告。", StandardCharsets.UTF_8.name());
        MimeBodyPart html = new MimeBodyPart();
        html.setContent("<p>请按时提交<strong>实验报告</strong>。</p>", "text/html; charset=UTF-8");
        alt.addBodyPart(plain);
        alt.addBodyPart(html);
        altPart.setContent(alt);
        mixed.addBodyPart(altPart);

        MimeBodyPart attachment = new MimeBodyPart();
        attachment.setDisposition(jakarta.mail.Part.ATTACHMENT);
        attachment.setFileName(MimeUtility.encodeText("实验模板.txt", StandardCharsets.UTF_8.name(), "B"));
        attachment.setDataHandler(new DataHandler(
                new ByteArrayDataSource("Template body".getBytes(StandardCharsets.UTF_8), "text/plain")));
        mixed.addBodyPart(attachment);

        msg.setContent(mixed);
        msg.saveChanges();
        msg.setHeader("Message-ID", "<demo-msg-1@example.com>");

        MimeContentParser.ParsedMimeMessage parsed = MimeContentParser.parse(msg, 42L);
        assertThat(parsed.uid()).isEqualTo(42L);
        assertThat(parsed.rfcMessageId()).isEqualTo("<demo-msg-1@example.com>");
        assertThat(parsed.inReplyTo()).isEqualTo("<parent-0@example.com>");
        assertThat(parsed.references()).containsExactly("<root-0@example.com>", "<parent-0@example.com>");
        assertThat(parsed.senderEmail()).isEqualTo("sender@example.com");
        assertThat(parsed.subject()).isEqualTo("软件体系结构实验通知");
        assertThat(parsed.contentText()).contains("请按时提交实验报告");
        assertThat(parsed.contentHtml()).contains("<strong>实验报告</strong>");
        assertThat(parsed.attachments()).hasSize(1);
        assertThat(parsed.attachments().get(0).filename()).isEqualTo("实验模板.txt");
    }

    @Test
    void parsesGb18030TextAndHtmlFallback() throws Exception {
        Session session = Session.getInstance(new Properties());
        MimeMessage msg = new MimeMessage(session);
        msg.setFrom(new InternetAddress("notice@example.com"));
        msg.addRecipient(jakarta.mail.Message.RecipientType.TO, new InternetAddress("user@example.com"));
        msg.setSubject("GBK Notice");
        msg.setContent("<div>您好，请查看进度</div>", "text/html; charset=GBK");
        msg.saveChanges();

        byte[] gbkHtml = "<div>您好，请查看进度</div>".getBytes(Charset.forName("GB18030"));
        msg.setDataHandler(new DataHandler(new ByteArrayDataSource(gbkHtml, "text/html; charset=GBK")));
        msg.saveChanges();

        MimeContentParser.ParsedMimeMessage parsed = MimeContentParser.parse(msg, 9L);
        assertThat(parsed.contentHtml()).contains("您好，请查看进度");
        assertThat(parsed.contentText()).contains("您好，请查看进度");
    }
}
