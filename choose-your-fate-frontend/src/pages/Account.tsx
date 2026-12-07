import CharacterView from "../components/CharacterView/CharacterView";
import { useAuth } from "../context/AuthContext";

export default function Account() {
  const { email, logout } = useAuth();

  return (
    <div className="flow-root">
      <p>
        {email ? `Signed in as ${email}` : "You are logged in"}
      </p>

      <button onClick={() => { void logout().catch(() => alert("Could not sign out.")); }}>Logout</button>
      <CharacterView />
    </div>
  );
}
