package com.eventdrop.messaging;

import com.eventdrop.config.AppConfig;
import jakarta.mail.*;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import java.util.Properties;

public final class EmailSender {
    private EmailSender() {}

    public static void send(String to, String subject, String textBody, String htmlBody) throws Exception {
        if (!"SMTP".equals(AppConfig.emailMode)) {
            System.out.println("[email:LOG] to=" + to + " subject=" + subject + "\n" + textBody);
            return;
        }
        Properties props = new Properties();
        props.put("mail.smtp.host", AppConfig.smtpHost);
        props.put("mail.smtp.port", String.valueOf(AppConfig.smtpPort));
        props.put("mail.smtp.auth", String.valueOf(!AppConfig.smtpUser.isBlank()));
        props.put("mail.smtp.starttls.enable", String.valueOf(AppConfig.smtpStartTls));
        props.put("mail.smtp.connectiontimeout", "15000");
        props.put("mail.smtp.timeout", "15000");
        Session session = Session.getInstance(props, new Authenticator() {
            @Override protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(AppConfig.smtpUser, AppConfig.smtpPassword);
            }
        });
        MimeMessage msg = new MimeMessage(session);
        msg.setFrom(new InternetAddress(AppConfig.emailFrom, AppConfig.emailFromName));
        msg.setRecipients(Message.RecipientType.TO, InternetAddress.parse(to));
        msg.setSubject(subject, "UTF-8");
        if (htmlBody != null) {
            var mp = new jakarta.mail.internet.MimeMultipart("alternative");
            var text = new jakarta.mail.internet.MimeBodyPart();
            text.setText(textBody, "UTF-8");
            var html = new jakarta.mail.internet.MimeBodyPart();
            html.setContent(htmlBody, "text/html; charset=UTF-8");
            mp.addBodyPart(text);
            mp.addBodyPart(html);
            msg.setContent(mp);
        } else {
            msg.setText(textBody, "UTF-8");
        }
        Transport.send(msg);
    }
}
