package dk.ek.gruppe2.chooseyourfate.enums;

/**
 * Whether a character belongs to a deletion that has been asked for but not carried out.
 *
 * <p>{@code PENDING_DELETION} is a semantic lock, not a soft delete. The row is still
 * there and can still be released, and until it is, reads must behave as though it were
 * gone: a character in this state is not listed, not loaded and not playable.
 */
public enum DeletionState {
    ACTIVE,
    PENDING_DELETION
}
