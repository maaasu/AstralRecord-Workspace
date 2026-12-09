package dev.astralrecord.server.feature.skill.scripting;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import org.graalvm.polyglot.Engine;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import dev.astralrecord.server.feature.skill.scripting.pilot.AllyRecoveryCirclePilot;
import dev.astralrecord.server.feature.skill.scripting.program.AllyRecoveryCircleProgram;
import dev.astralrecord.server.infrastructure.scripting.GraalBundleLoader;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.server.infrastructure.scripting.ScriptCapabilityCompiler;
import dev.astralrecord.server.infrastructure.scripting.ScriptDeploymentSettings;

/**
 * REST宣言からスクリプトのパラメータと能力を確定する。準備は配備側で行い、戦闘tickには持ち込まない。
 */
public final class DynamicSkillBindings {
    private static final String CAPABILITY = "shared-heal-v1";
    private static final String HOOK = "declareSharedHeal";
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_.:-]{0,127}");
    private static final Pattern PARAMETER = Pattern.compile("[a-zA-Z][a-zA-Z0-9_]{0,63}");

    public record MasterVersion(String revision, String generation) {
        public MasterVersion {
            if (Objects.requireNonNull(revision).isBlank() || Objects.requireNonNull(generation).isBlank())
                throw new IllegalArgumentException("Missing master identity");
        }
    }

    public record MasterCandidate(MasterVersion version, Map<ScriptRegistry.Key, String> healBindings,
                           Map<ScriptRegistry.Key, AllyRecoveryCircleProgram.Binding> circleBindings) {
        public MasterCandidate {
            Objects.requireNonNull(version);
            healBindings = Map.copyOf(healBindings);
            circleBindings = Map.copyOf(circleBindings);
        }

        public Set<ScriptRegistry.Key> keys() {
            var keys = new java.util.HashSet<>(healBindings.keySet());
            keys.addAll(circleBindings.keySet());
            return Set.copyOf(keys);
        }

        public static MasterCandidate fromRest(MasterData.Snapshot master) throws IOException {
            return fromRest(new MasterVersion(master.revision(), master.generation()), master.skills());
        }

        public static MasterCandidate fromRest(MasterVersion version, Map<String, JsonObject> rows) throws IOException {
            var bindings = new HashMap<ScriptRegistry.Key, String>();
            var circles = new HashMap<ScriptRegistry.Key, AllyRecoveryCircleProgram.Binding>();
            for (var entry : rows.entrySet()) {
                var row = entry.getValue();
                if (row.has("scriptBinding"))
                    throw new IOException("Use params.scriptBinding for REST skill: " + entry.getKey());
                if (row.has(AllyRecoveryCircleProgram.BINDINGS))
                    throw new IOException("Use params.scriptBindingsV2 for REST skill: " + entry.getKey());
                if (!(row.get("params") instanceof JsonObject values)) continue;
                if (values.has(AllyRecoveryCircleProgram.BINDINGS)) {
                    if (!(values.get(AllyRecoveryCircleProgram.BINDINGS) instanceof JsonObject next))
                        throw new IOException("Invalid REST scriptBindingsV2: " + entry.getKey());
                    if (next.has(AllyRecoveryCircleProgram.FAMILY)) {
                        var circle = AllyRecoveryCircleProgram.masterBinding(entry.getKey(), row);
                        var key = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, circle.implementationId());
                        if (circles.putIfAbsent(key, circle) != null || bindings.containsKey(key))
                            throw new IOException("Duplicate REST script implementation: " + key.id());
                        continue;
                    }
                }
                if (!values.has("scriptBinding")) continue;
                var declaration = values.get("scriptBinding");
                var passive = row.get("passive");
                if (!(declaration instanceof JsonObject fields)
                        || !fields.keySet().equals(Set.of("capability", "percentParam"))
                        || !CAPABILITY.equals(text(fields, "capability"))
                        || !"SKILL".equals(text(row, "type"))
                        || !entry.getKey().equals(text(row, "id")) || (passive != null && !passive.isJsonNull()))
                    throw new IOException("Invalid REST active skill binding: " + entry.getKey());
                var implementation = text(row, "implementationId");
                var parameter = text(fields, "percentParam");
                if (!ID.matcher(implementation).matches() || !PARAMETER.matcher(parameter).matches()
                        || boundedPercent(values, parameter).isEmpty())
                    throw new IOException("Invalid REST shared heal parameter: " + entry.getKey());
                var key = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, implementation);
                if (bindings.putIfAbsent(key, parameter) != null || circles.containsKey(key))
                    throw new IOException("Duplicate REST script implementation: " + implementation);
            }
            return new MasterCandidate(version, bindings, circles);
        }
    }

    /** Not a guest object or live entity. Read the resolved parameter when admitting a real cast. */
    public record HealPlan(String percentParam) {
        public HealPlan {
            if (!PARAMETER.matcher(Objects.requireNonNull(percentParam)).matches())
                throw new IllegalArgumentException("Invalid typed heal plan");
        }

        public OptionalDouble resolvedPercent(JsonObject resolvedParameters) {
            // The resolved REST value is authoritative; reject unsafe values rather than silently clamping.
            return boundedPercent(resolvedParameters, percentParam);
        }
    }

    public record Published(MasterVersion master, ScriptCapabilityCompiler.Generation generation,
                     Map<ScriptRegistry.Key, HealPlan> heals,
                     Map<ScriptRegistry.Key, AllyRecoveryCircleProgram.Approved> circles) {
        public Published {
            heals = Map.copyOf(heals);
            circles = Map.copyOf(circles);
        }

        public Optional<HealPlan> heal(MasterVersion version, String implementationId) {
            if (!master.equals(version) || implementationId == null || !ID.matcher(implementationId).matches())
                return Optional.empty();
            return Optional.ofNullable(heals.get(new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, implementationId)));
        }
    }

    private record External(MasterVersion expectedMaster, ScriptBundle bundle) {}
    private final Engine engine;
    private final GraalScriptRuntime.Limits limits;
    private final List<ScriptCapabilityCompiler.Capability<?>> existingCapabilities;
    private final Path trustedRoot;
    private MasterCandidate master;
    private External external;
    private volatile Published current;

    public DynamicSkillBindings(Engine engine, GraalScriptRuntime.Limits limits,
                         List<ScriptCapabilityCompiler.Capability<?>> existingCapabilities, Path trustedRoot) {
        this.engine = Objects.requireNonNull(engine);
        this.limits = Objects.requireNonNull(limits);
        this.existingCapabilities = List.copyOf(existingCapabilities);
        if (!trustedRoot.isAbsolute()) throw new IllegalArgumentException("Expected a trusted absolute root");
        this.trustedRoot = trustedRoot.normalize();
    }

    public synchronized void stageMaster(MasterCandidate candidate) {
        master = Objects.requireNonNull(candidate);
    }

    /** The expected master identity must come from trusted deployment orchestration, not this manifest. */
    public synchronized void stageExternal(MasterVersion expectedMaster) throws IOException {
        external = null;
        var bundle = ScriptBundle.read(trustedRoot.resolve("current"));
        checkApproval(bundle.fingerprint());
        external = new External(Objects.requireNonNull(expectedMaster), bundle);
    }

    /** Nothing is published on missing, unmatched or rejected input; readers keep the previous pair. */
    public synchronized boolean publishStaged() throws Exception {
        if (master == null || external == null || !master.version().equals(external.expectedMaster())) return false;
        var expected = external.bundle().fingerprint();
        checkApproval(expected);

        var previous = current;
        if (previous != null && previous.master().equals(master.version())
                && previous.generation().manifestFingerprint().equals(expected)) return false;

        var dynamic = capabilities(master, engine, limits);
        var all = new ArrayList<ScriptCapabilityCompiler.Capability<?>>(existingCapabilities);
        all.addAll(dynamic);
        var circles = circleCapabilities(master, engine, limits);
        all.addAll(circles);
        // This compiler checks the original manifest against the entire union, including existing capabilities.
        var generation = new ScriptCapabilityCompiler(all).prepare(external.bundle(), expected);
        var heals = new HashMap<ScriptRegistry.Key, HealPlan>();
        for (var declaration : dynamic) heals.put(declaration.key(), generation.required(declaration));
        var preparedCircles = new HashMap<ScriptRegistry.Key, AllyRecoveryCircleProgram.Approved>();
        for (var declaration : circles) preparedCircles.put(declaration.key(), generation.required(declaration));
        checkApproval(expected);
        current = new Published(master.version(), generation, heals, preparedCircles);
        return true;
    }

    public Optional<Published> current() { return Optional.ofNullable(current); }

    private void checkApproval(String expected) throws IOException {
        if (ScriptDeploymentSettings.readApprovedCurrent(trustedRoot.resolve("approved-current.sha256"))
                .filter(expected::equals).isEmpty()) throw new IOException("Shared skill package is not approved");
    }

    /** 既存のフェーズで使う型付き処理だけを合成する。準備側から呼び出し、戦闘tickでは呼ばない。 */
    public static List<ScriptCapabilityCompiler.Capability<HealPlan>> capabilities(MasterCandidate master,
            Engine engine, GraalScriptRuntime.Limits limits) {
        var result = new ArrayList<ScriptCapabilityCompiler.Capability<HealPlan>>();
        for (var entry : master.healBindings().entrySet()) {
            var key = entry.getKey();
            var parameter = entry.getValue();
            result.add(new ScriptCapabilityCompiler.Capability<>(key, HealPlan.class,
                    input -> input.result(compileHeal(input, parameter, engine, limits))));
        }
        return List.copyOf(result);
    }

    public static List<ScriptCapabilityCompiler.Capability<AllyRecoveryCircleProgram.Approved>> circleCapabilities(
            MasterCandidate master, Engine engine, GraalScriptRuntime.Limits limits) {
        var result = new ArrayList<ScriptCapabilityCompiler.Capability<AllyRecoveryCircleProgram.Approved>>();
        for (var entry : master.circleBindings().entrySet()) {
            var key = entry.getKey();
            var binding = entry.getValue();
            var pilot = new AllyRecoveryCirclePilot(key, engine, limits, ignored -> {});
            result.add(new ScriptCapabilityCompiler.Capability<>(key, AllyRecoveryCircleProgram.Approved.class,
                    input -> input.result(pilot.load(input.singleEntryBundle()).approve(binding))));
        }
        return List.copyOf(result);
    }

    private static HealPlan compileHeal(ScriptCapabilityCompiler.Partition input, String parameter,
                                       Engine engine, GraalScriptRuntime.Limits limits) throws Exception {
        var owned = new ArrayList<GraalScriptRuntime>(1);
        var loader = new GraalBundleLoader(engine, limits,
                Map.of(ScriptRegistry.Kind.SKILL, Set.of(HOOK)), owned::add);
        Throwable original = null;
        try {
            var runtime = loader.load(input.singleEntryBundle());
            var json = runtime.invoke(input.key(), HOOK, "{}").toCompletableFuture().get();
            return decodeHeal(json, parameter);
        } catch (Exception | Error failure) {
            original = failure;
            throw failure;
        } finally {
            boolean interrupted = Thread.interrupted() || original instanceof InterruptedException;
            try {
                for (var runtime : owned) runtime.close();
                for (var runtime : owned) runtime.termination().toCompletableFuture().get(10, TimeUnit.SECONDS);
            } catch (Exception cleanup) {
                if (cleanup instanceof InterruptedException) interrupted = true;
                if (original == null) throw cleanup;
                original.addSuppressed(cleanup);
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private static HealPlan decodeHeal(String json, String parameter) throws IOException {
        if (json.length() > 1024) throw new IOException("Shared heal declaration too large");
        try (var input = new JsonReader(new StringReader(json))) {
            input.setStrictness(Strictness.STRICT);
            input.beginObject();
            Boolean capability = null, binding = null;
            while (input.hasNext()) {
                switch (input.nextName()) {
                    case "capability" -> {
                        if (capability != null || input.peek() != JsonToken.STRING
                                || !CAPABILITY.equals(input.nextString())) throw new IOException("Invalid heal capability");
                        capability = true;
                    }
                    case "percentParam" -> {
                        if (binding != null || input.peek() != JsonToken.STRING
                                || !parameter.equals(input.nextString())) throw new IOException("Invalid heal binding");
                        binding = true;
                    }
                    default -> throw new IOException("Unknown heal declaration field");
                }
            }
            input.endObject();
            if (capability == null || binding == null || input.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("Incomplete shared heal declaration");
            return new HealPlan(parameter);
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            throw new IOException("Invalid shared heal declaration", invalid);
        }
    }

    private static OptionalDouble boundedPercent(JsonObject values, String parameter) {
        if (values != null && values.get(parameter) instanceof JsonPrimitive value && value.isNumber()) {
            double percent = value.getAsDouble();
            if (Double.isFinite(percent) && percent > 0 && percent <= 100) return OptionalDouble.of(percent);
        }
        return OptionalDouble.empty();
    }

    private static String text(JsonObject fields, String key) {
        return fields.get(key) instanceof JsonPrimitive value && value.isString() ? value.getAsString() : "";
    }
}
