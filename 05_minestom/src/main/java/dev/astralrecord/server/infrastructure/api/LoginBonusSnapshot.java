package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

final class LoginBonusSnapshot {

    private LoginBonusSnapshot() {}

    static Set<LocalDate> claimDates(JsonElement result, UUID account, YearMonth month) throws IOException {
        if (!(result instanceof JsonArray rows)) throw new IOException("ログイン報酬履歴の形式が不正です");
        var resultDates = new HashSet<LocalDate>();
        try {
            for (var item : rows) {
                if (!(item instanceof JsonObject row)
                        || !account.toString().equalsIgnoreCase(string(row, "accountId")))
                    throw new IOException("ログイン報酬履歴のアカウントが一致しません");
                var date = LocalDate.parse(string(row, "claimDate"));
                if (!YearMonth.from(date).equals(month) || !resultDates.add(date))
                    throw new IOException("ログイン報酬履歴の日付が不正です");
            }
        } catch (DateTimeParseException invalid) {
            throw new IOException("ログイン報酬履歴の日付が不正です", invalid);
        }
        return Set.copyOf(resultDates);
    }

    static JsonObject section(LocalDate day, long revision) {
        var dates = new JsonArray();
        dates.add(day.toString());
        var section = new JsonObject();
        section.addProperty("clientRevision", revision);
        section.add("claimDates", dates);
        return section;
    }

    static void confirm(JsonObject ack, LocalDate day, long revision) throws IOException {
        try {
            if (ack.get("loginBonusClaims") instanceof JsonObject saved
                    && saved.get("clientRevision") instanceof JsonPrimitive value && value.isNumber()
                    && value.getAsBigDecimal().compareTo(java.math.BigDecimal.valueOf(revision)) == 0
                    && saved.get("claims") instanceof JsonArray dates && dates.size() == 1
                    && dates.get(0) instanceof JsonObject row && day.toString().equals(string(row, "claimDate"))
                    && !string(row, "claimedAt").isBlank()
                    && !UUID.fromString(string(row, "loginBonusClaimId")).equals(new UUID(0, 0))) return;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("ログイン報酬の保存結果が不正です", invalid);
        }
        throw new IOException("ログイン報酬の保存結果が一致しません");
    }

    private static String string(JsonObject row, String key) throws IOException {
        if (row.get(key) instanceof JsonPrimitive value && value.isString()) return value.getAsString();
        throw new IOException("ログイン報酬の応答に必要項目がありません: " + key);
    }
}
