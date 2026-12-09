package dev.astralrecord.server.infrastructure.scripting;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** スクリプト公開処理から読み取り専用の運用表示に渡す。不変値であり、I/O、承認、復旧は行わない。 */
public record ScriptDeploymentStatus(Instant observedAt, Outcome outcome, Reason reason,
                                     Optional<Published> active, Optional<Candidate> candidate) {
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern GENERATION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}");

    public enum Outcome { NOT_STARTED, READY_TO_PUBLISH, PUBLISHED, WAITING_FOR_PAIR, RETAINED, FAILED }

    public enum Reason {
        NONE, WAITING_FOR_MATCHING_PAIR,
        APPROVAL_MISSING, APPROVAL_MISMATCH, APPROVAL_CHANGED, BAD_APPROVAL_RECEIPT,
        INVALID_MANIFEST, INCOMPATIBLE_PAIR, MASTER_CHANGED, PROGRAM_REJECTED,
        WATCHER_UNAVAILABLE, NO_AUTHORIZED_BOOT_PAIR
    }

    public enum Source {
        BUNDLED, CURRENT_RECEIPT, CURRENT_PIN, LAST_KNOWN_GOOD, HOT_UPDATE
    }

    public record RestVersion(String revision, String generation) {
        public RestVersion {
            requireMatch(REVISION, revision, "Invalid REST seed revision");
            requireMatch(GENERATION, generation, "Invalid REST generation");
        }
    }

    /** 元のマニフェストSHA-256を使う。発動世代やスキル単体の指紋で代用しない。 */
    public record Version(String manifestFingerprint, RestVersion rest) {
        public Version {
            requireFingerprint(manifestFingerprint);
            Objects.requireNonNull(rest);
        }
    }

    public record Published(Version version, Source source, Instant publishedAt) {
        public Published {
            Objects.requireNonNull(version);
            Objects.requireNonNull(source);
            Objects.requireNonNull(publishedAt);
        }
    }

    /** 読込が失敗した段階では、指紋・REST版・起動枠が判明していないこともある。 */
    public record Candidate(Optional<String> manifestFingerprint, Optional<RestVersion> rest, Optional<Source> source) {
        public Candidate {
            Objects.requireNonNull(manifestFingerprint).ifPresent(ScriptDeploymentStatus::requireFingerprint);
            Objects.requireNonNull(rest);
            Objects.requireNonNull(source);
        }

        public static Candidate pair(Version version, Source source) {
            return new Candidate(Optional.of(version.manifestFingerprint()), Optional.of(version.rest()), Optional.of(source));
        }

        public static Candidate artifact(String manifestFingerprint, Source source) {
            return new Candidate(Optional.of(manifestFingerprint), Optional.empty(), Optional.of(source));
        }

        public static Candidate unknown() {
            return new Candidate(Optional.empty(), Optional.empty(), Optional.empty());
        }

        private boolean isPair() {
            return manifestFingerprint.isPresent() && rest.isPresent() && source.isPresent();
        }
    }

    public ScriptDeploymentStatus {
        Objects.requireNonNull(observedAt);
        Objects.requireNonNull(outcome);
        Objects.requireNonNull(reason);
        Objects.requireNonNull(active);
        Objects.requireNonNull(candidate);
        boolean valid = switch (outcome) {
            case NOT_STARTED -> reason == Reason.NONE && active.isEmpty() && candidate.isEmpty();
            case READY_TO_PUBLISH -> reason == Reason.NONE && candidate.filter(Candidate::isPair).isPresent();
            case PUBLISHED -> reason == Reason.NONE && active.isPresent() && candidate.isEmpty();
            case WAITING_FOR_PAIR -> reason == Reason.WAITING_FOR_MATCHING_PAIR && candidate.isPresent();
            case RETAINED -> isFailure(reason) && active.isPresent() && candidate.isPresent();
            case FAILED -> isFailure(reason) && active.isEmpty() && candidate.isPresent();
        };
        if (!valid) throw new IllegalArgumentException("Inconsistent script deployment status");
    }

    public static ScriptDeploymentStatus initial(Instant now) {
        return new ScriptDeploymentStatus(now, Outcome.NOT_STARTED, Reason.NONE, Optional.empty(), Optional.empty());
    }

    /** 候補は揃ったが、実際の公開はまだ行っていない。既存の読み取り側には旧版を示す。 */
    public ScriptDeploymentStatus readyToPublish(Instant now, Candidate next) {
        return new ScriptDeploymentStatus(now, Outcome.READY_TO_PUBLISH, Reason.NONE, active, Optional.of(next));
    }

    /** マスターと成果物の両方が公開された後にだけ記録する。 */
    public ScriptDeploymentStatus published(Instant now, Version version, Source source) {
        return new ScriptDeploymentStatus(now, Outcome.PUBLISHED, Reason.NONE,
                Optional.of(new Published(version, source, now)), Optional.empty());
    }

    public ScriptDeploymentStatus waitingForPair(Instant now, Candidate next) {
        return new ScriptDeploymentStatus(now, Outcome.WAITING_FOR_PAIR, Reason.WAITING_FOR_MATCHING_PAIR,
                active, Optional.of(next));
    }

    /** 旧版を利用可能な場合だけ RETAINED。コールド起動失敗を旧版維持と取り違えない。 */
    public ScriptDeploymentStatus rejected(Instant now, Reason failure, Candidate attempted) {
        return new ScriptDeploymentStatus(now, active.isPresent() ? Outcome.RETAINED : Outcome.FAILED,
                failure, active, Optional.of(attempted));
    }

    /** 自由文や例外、ファイルパスを受け取らない機械可読の一行。呼出側で任意の場所へ記録する。 */
    public String structuredLine() {
        var line = new StringBuilder("script_deployment outcome=").append(outcome)
                .append(" reason=").append(reason).append(" at=").append(observedAt);
        active.ifPresent(published -> {
            line.append(" active_manifest=").append(published.version().manifestFingerprint());
            appendRest(line, "active", published.version().rest());
            line.append(" active_source=").append(published.source())
                    .append(" published_at=").append(published.publishedAt());
        });
        candidate.ifPresent(attempt -> {
            attempt.manifestFingerprint().ifPresent(hash -> line.append(" candidate_manifest=").append(hash));
            attempt.rest().ifPresent(rest -> appendRest(line, "candidate", rest));
            attempt.source().ifPresent(from -> line.append(" candidate_source=").append(from));
        });
        return line.toString();
    }

    private static void appendRest(StringBuilder line, String label, RestVersion rest) {
        line.append(' ').append(label).append("_rest_revision=").append(rest.revision())
                .append(' ').append(label).append("_rest_generation=").append(rest.generation());
    }

    private static boolean isFailure(Reason reason) {
        return reason != Reason.NONE && reason != Reason.WAITING_FOR_MATCHING_PAIR;
    }

    private static void requireFingerprint(String value) {
        requireMatch(SHA256, value, "Invalid script manifest fingerprint");
    }

    private static void requireMatch(Pattern pattern, String value, String error) {
        if (value == null || !pattern.matcher(value).matches()) throw new IllegalArgumentException(error);
    }
}
