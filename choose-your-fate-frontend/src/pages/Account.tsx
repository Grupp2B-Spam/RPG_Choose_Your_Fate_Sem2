import CharacterView from "../components/CharacterView/CharacterView";
import { useAuth } from "../context/AuthContext";

export default function Account() {
  const { logout } = useAuth();

  return (
    <div className="flow-root">
      <p>
        You are logged in
      </p>

      <button onClick={() => { void logout().catch(() => alert("Could not sign out.")); }}>Logout</button>
      <CharacterView />
    </div>
  );
}