package dk.ek.gruppe2.accountmanager.deletion;

/**
 * The identity half of the saga: Keycloak holds the account itself, not a copy of it.
 *
 * <p>Disabling is the first step of phase 1 and the last thing compensation undoes, so
 * that at no point is the data marked while the user can still sign in and change it.
 */
interface IdentityAdmin {

    /** Phase 1, step 0. Compensatable. */
    void disable(String subject);

    /** The compensation for {@link #disable}. */
    void enable(String subject);

    /** Phase 2, last step. Not compensatable, and not meant to be. */
    void delete(String subject);

    /** Something in the identity provider refused or could not be reached. */
    class IdentityAdminException extends RuntimeException {
        public IdentityAdminException(String message) {
            super(message);
        }

        public IdentityAdminException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
