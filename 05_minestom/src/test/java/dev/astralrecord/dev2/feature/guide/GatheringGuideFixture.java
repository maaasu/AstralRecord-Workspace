package dev.astralrecord.dev2.feature.guide;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Uses the real guide evaluator with fake account-scoped persistence. */
public final class GatheringGuideFixture {
    private final UUID account;
    private final GuideService.Context context;
    private final GuideService service;
    private boolean completed;
    private int writes;

    public GatheringGuideFixture(UUID account, UUID player) {
        this(account, player, "herbs");
    }

    public GatheringGuideFixture(UUID account, UUID player, String target) {
        this.account = account;
        this.context = new GuideService.Context(player, account, "ja");
        service = new GuideService((method, path, body) -> {
            if (path.equals("guide") && method.equals("GET")) return JsonParser.parseString("""
                    [{"id":"beginner_onboarding","schemaVersion":3,"title":"採集",
                    "steps":[{"id":"gather_herbs","text":"草を採る",
                    "condition":{"type":"GATHERING_COMPLETED","targetIds":[%s]}}]}]
                    """.formatted(new com.google.gson.JsonPrimitive(target)));
            String base = "account-guide/" + account;
            if (path.equals(base) && method.equals("GET")) {
                var result = new JsonObject();
                var steps = new JsonArray();
                result.addProperty("accountId", account.toString());
                if (completed) steps.add(row());
                result.add("completedSteps", steps);
                return result;
            }
            if (path.equals(base + "/steps/complete") && method.equals("POST")
                    && body.get("guideId").getAsString().equals("beginner_onboarding")
                    && body.get("stepId").getAsString().equals("gather_herbs")
                    && body.get("updatedBy").getAsString().equals(player.toString())) {
                writes++;
                completed = true;
                return row();
            }
            throw new AssertionError(method + " " + path);
        });
    }

    public boolean apply(UUID owner, GuideService.Signal signal, BooleanSupplier current) throws IOException {
        if (!account.equals(owner) || !current.getAsBoolean()) return false;
        var update = service.update(context, new GuideService.Progress(account), List.of(signal), false, current);
        return update.completed().contains(new GuideService.Key("beginner_onboarding", "gather_herbs"));
    }

    public int writes() { return writes; }

    private JsonObject row() {
        var result = new JsonObject();
        result.addProperty("accountId", account.toString());
        result.addProperty("guideId", "beginner_onboarding");
        result.addProperty("stepId", "gather_herbs");
        return result;
    }
}
