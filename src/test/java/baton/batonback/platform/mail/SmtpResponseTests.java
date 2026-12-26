package baton.batonback.platform.mail;

import baton.batonback.platform.NotificationMail.Result;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import static org.assertj.core.api.Assertions.assertThat;

/** 루프백의 일회용 SMTP 서버로 실제 메일 라이브러리의 성공·실패 응답을 확인한다. */
class SmtpResponseTests {

    /** 주소 거부와 본문 전송 후 거부를 구별하고, 최종 응답이 사라진 경우에는 성공으로 추정하지 않는다. */
    @ParameterizedTest
    @CsvSource({"250,250,ACCEPTED", "450,250,TEMPORARY_FAILURE", "550,250,REJECTED",
            "250,451,TEMPORARY_FAILURE", "250,554,REJECTED", "250,0,UNKNOWN"})
    void classifiesSmtpReply(int addressReply, int dataReply, Result expected) throws Exception {
        var host = InetAddress.getLoopbackAddress();
        try (var server = new ServerSocket(0, 1, host);
             var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(5000);
            var response = worker.submit(() -> {
                respond(server, addressReply, dataReply);
                return null;
            });
            var sender = new JavaMailSenderImpl();
            sender.setHost(host.getHostAddress());
            sender.setPort(server.getLocalPort());
            sender.getJavaMailProperties().setProperty("mail.smtp.localhost", "localhost");
            sender.getJavaMailProperties().setProperty("mail.smtp.connectiontimeout", "3000");
            sender.getJavaMailProperties().setProperty("mail.smtp.timeout", "3000");
            var mail = new SmtpNotificationMail(sender, new SesMailConfiguration());
            var result = mail.send("member@example.invalid", "test", "message");
            response.get(6, TimeUnit.SECONDS);
            assertThat(result).isEqualTo(expected);
        }
    }

    /** 본문과 주소는 저장하지 않는다. 응답 코드 0은 본문을 받은 직후 연결이 끊긴 상황이다. */
    private void respond(ServerSocket server, int addressReply, int dataReply) throws IOException {
        try (var client = server.accept();
             var in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
             var out = new PrintWriter(client.getOutputStream(), true, StandardCharsets.US_ASCII)) {
            client.setSoTimeout(5000);
            out.print("220 localhost\r\n");
            out.flush();
            boolean body = false;
            String line;
            while ((line = in.readLine()) != null) {
                if (body) {
                    if (!line.equals(".")) continue;
                    if (dataReply == 0) return;
                    out.print(dataReply + " data\r\n");
                    body = false;
                } else if (line.startsWith("RCPT TO:")) {
                    out.print(addressReply + " address\r\n");
                } else if (line.equals("DATA")) {
                    body = true;
                    out.print("354 start\r\n");
                } else if (line.equals("QUIT")) {
                    out.print("221 bye\r\n");
                    out.flush();
                    return;
                } else {
                    out.print("250 ok\r\n");
                }
                out.flush();
            }
        }
    }
}
