package shop.admin;

import java.math.BigInteger;
import java.text.NumberFormat;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component("adminFormat")
public class AdminFormat {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.of("Asia/Seoul"));

    public String date(OffsetDateTime value) {
        return DATE.format(value);
    }

    public String money(String value) {
        return NumberFormat.getIntegerInstance(Locale.KOREA).format(new BigInteger(value)) + "원";
    }

    public String subtotal(String price, int quantity) {
        return money(new BigInteger(price).multiply(BigInteger.valueOf(quantity)).toString());
    }

    public String orderStatus(String status) {
        return switch (status) {
            case "PENDING" -> "처리 중";
            case "CONFIRMED" -> "확정";
            case "REJECTED" -> "거절";
            default -> status;
        };
    }
}
