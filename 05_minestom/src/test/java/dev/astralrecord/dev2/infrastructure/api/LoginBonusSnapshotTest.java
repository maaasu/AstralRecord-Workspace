package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Set;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

public class LoginBonusSnapshotTest {
    private static final UUID ACCOUNT = UUID.fromString("10100101-aaaa-bbbb-cccc-a1b2c3d4e5f6");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 6);
    private static final YearMonth MONTH = YearMonth.from(DAY);

    @Test public void historyMatchesAccountAndRequestedMonth() throws IOException {
        var row = "{\"accountId\":\"" + ACCOUNT + "\",\"claimDate\":\"" + DAY + "\"}";
        assertEquals(Set.of(DAY), LoginBonusSnapshot.claimDates(JsonParser.parseString("[" + row + "]"), ACCOUNT, MONTH));
        assertThrows(IOException.class, () -> LoginBonusSnapshot.claimDates(
                JsonParser.parseString("[" + row + "]"), UUID.randomUUID(), MONTH));
        assertThrows(IOException.class, () -> LoginBonusSnapshot.claimDates(
                JsonParser.parseString("[" + row + "]"), ACCOUNT, MONTH.minusMonths(1)));
        assertThrows(IOException.class, () -> LoginBonusSnapshot.claimDates(
                JsonParser.parseString("[" + row + "," + row + "]"), ACCOUNT, MONTH));
    }

    @Test public void acknowledgeExactlyTheRequestedDateAndRevision() throws IOException {
        var section = LoginBonusSnapshot.section(DAY, 5);
        assertEquals(5, section.get("clientRevision").getAsLong());
        assertEquals(DAY.toString(), section.getAsJsonArray("claimDates").get(0).getAsString());
        var ack = JsonParser.parseString("""
                {"loginBonusClaims":{"clientRevision":5,"claims":[{"claimDate":"2026-12-06",
                "claimedAt":"2026-12-06T03:00:00Z","loginBonusClaimId":"12121212-1212-1212-1212-121212121212"}]}}
                """).getAsJsonObject();
        LoginBonusSnapshot.confirm(ack, DAY, 5);
        assertThrows(IOException.class, () -> LoginBonusSnapshot.confirm(ack, DAY.minusDays(1), 5));
        assertThrows(IOException.class, () -> LoginBonusSnapshot.confirm(ack, DAY, 6));
        assertThrows(IOException.class, () -> LoginBonusSnapshot.confirm(new JsonObject(), DAY, 5));
    }
}
