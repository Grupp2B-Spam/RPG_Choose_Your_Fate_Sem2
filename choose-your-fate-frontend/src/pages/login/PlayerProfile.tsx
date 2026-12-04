import { useEffect, useState, type FormEvent } from "react";
import {
  loadAccountProfile,
  saveAccountProfile,
  signOutOfAccount,
  type AccountProfile,
} from "../../api/accountProfile";
import "./Login.css";

export default function PlayerProfile() {
  const [identity, setIdentity] = useState<AccountProfile>();
  const [error, setError] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState(false);

  useEffect(() => {
    let active = true;
    void loadAccountProfile().then(
      (result) => {
        if (active) {
          setIdentity(result);
          setDisplayName(result.profile?.displayName ?? "");
        }
      },
      (reason: unknown) => {
        if (active) {
          setError(reason instanceof Error ? reason.message : "Your profile could not be loaded.");
        }
      },
    );
    return () => {
      active = false;
    };
  }, []);

  async function saveProfile(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!displayName.trim() || saving) return;
    setSaving(true);
    setSaved(false);
    setError("");
    try {
      const result = await saveAccountProfile(displayName.trim());
      setIdentity(result);
      setDisplayName(result.profile?.displayName ?? "");
      setSaved(true);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Your profile could not be saved.");
    } finally {
      setSaving(false);
    }
  }

  async function signOut() {
    try {
      await signOutOfAccount();
    } catch {
      setError("You could not be signed out. Try again.");
    }
  }

  return (
    <main className="center-content">
      <section aria-labelledby="player-profile-title">
        <h1 id="player-profile-title">Your player profile</h1>
        {!identity && !error && <p role="status">Loading your profile…</p>}
        {error && <p role="alert">{error}</p>}
        {identity && (
          <>
            {identity.username && <p>Signed in as {identity.username}</p>}
            <form onSubmit={saveProfile}>
              <label htmlFor="profile-display-name">Display name</label>
              <input
                id="profile-display-name"
                value={displayName}
                onChange={(event) => {
                  setDisplayName(event.target.value);
                  setSaved(false);
                }}
                maxLength={80}
                required
                disabled={saving}
              />
              <button
                type="submit"
                disabled={!displayName.trim() || displayName.trim() === identity.profile?.displayName || saving}
              >
                {saving ? "Saving…" : "Save profile"}
              </button>
              {saved && <p role="status">Profile saved.</p>}
            </form>
            <button type="button" onClick={signOut}>Sign out of Keycloak</button>
          </>
        )}
        <p><a href="/">Back to game login</a></p>
      </section>
    </main>
  );
}
