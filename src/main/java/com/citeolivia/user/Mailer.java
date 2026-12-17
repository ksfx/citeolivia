package com.citeolivia.user;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * E-mail via SMTP (P8). Active only if SMTP ({@code spring.mail.host}, from the environment) and a
 * sender address ({@code citeolivia.mail.from}) are configured – otherwise nothing is sent and nothing
 * fails. Mails are sent in the background: the answer time of e.g. "forgot password" must not reveal
 * whether an account exists, and an SMTP problem must not break the user's action.
 */
@Component
public class Mailer {

    private static final Logger log = LoggerFactory.getLogger(Mailer.class);

    private final JavaMailSender sender;
    private final String from;
    private final String replyTo;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    Mailer(
            ObjectProvider<JavaMailSender> sender,
            @Value("${citeolivia.mail.from:}") String from,
            @Value("${citeolivia.operator.email:}") String replyTo) {
        this.sender = sender.getIfAvailable();
        this.from = from == null || from.isBlank() ? null : from.strip();
        // answers (e.g. data copy after a withdrawal) go to the operator's contact address
        this.replyTo = replyTo == null || replyTo.isBlank() ? null : replyTo.strip();
        if (!isEnabled()) {
            log.info("E-Mail-Versand ist aus (spring.mail.host und citeolivia.mail.from setzen, um ihn einzuschalten)");
        }
    }

    public boolean isEnabled() {
        return sender != null && from != null;
    }

    /** Sends a plain text mail in the background; does nothing if mail is not configured. */
    public void send(String to, String subject, String text) {
        if (!isEnabled() || to == null || to.isBlank()) {
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        if (replyTo != null) {
            message.setReplyTo(replyTo);
        }
        message.setTo(to);
        message.setSubject(subject);
        message.setText(text + SIGNATURE);
        executor.execute(() -> {
            try {
                sender.send(message);
            } catch (RuntimeException e) {
                log.warn("Mail '{}' could not be sent: {}", subject, e.getMessage());
            }
        });
    }

    private static final String SIGNATURE = "\n\n-- \nCiteOlivia · Große Gedanken. Sauber belegt.\n";
}
