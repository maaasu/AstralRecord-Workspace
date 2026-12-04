package dev.astralrecord.dev2.feature.character;

/** SQLで論理削除された選択IDはREST上では存在しないIDと同じ404になる。 */
public record CharacterLoad(Status status, CharacterState state) {
    public enum Status { READY, USER_NOT_FOUND, NO_SELECTION, SELECTED_UNAVAILABLE, OWNER_MISMATCH }
}
