package com.veyra.notification.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailParseException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/** Works with every provider that offers SMTP, and with Mailpit in development. */
@Component
class SmtpEmailSender implements EmailSender {

    private final JavaMailSender mail;
    private final String from;

    SmtpEmailSender(JavaMailSender mail, @Value("${veyra.notification.from}") String from) {
        this.mail = mail;
        this.from = from;
    }

    @Override
    public void send(Email email) {
        MimeMessage message = mail.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(email.to());
            helper.setSubject(email.subject());
            helper.setText(email.text());
            message.setHeader("Message-ID", "<" + email.id() + from.substring(from.indexOf('@')) + ">");
        } catch (MessagingException e) {
            throw new MailParseException(e);
        }
        mail.send(message);
    }
}
