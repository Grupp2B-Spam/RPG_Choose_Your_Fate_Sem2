package storypath;

import java.math.BigInteger;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public final class History {
    private final String url;
    History(String path) throws SQLException {
        url = "jdbc:sqlite:" + path;
        try (var db = open(); var s = db.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("CREATE TABLE IF NOT EXISTS owner(characterId TEXT PRIMARY KEY, issuer TEXT NOT NULL, subject TEXT NOT NULL)");
            s.execute("CREATE INDEX IF NOT EXISTS owner_player ON owner(issuer,subject)");
            s.execute("""
                CREATE TABLE IF NOT EXISTS choice(eventId TEXT PRIMARY KEY, occurredAt TEXT NOT NULL, characterId TEXT NOT NULL,
                sceneId TEXT NOT NULL, sceneVersion TEXT NOT NULL, choiceId TEXT NOT NULL,
                choiceLabel TEXT NOT NULL, beat TEXT NOT NULL, destinationSceneId TEXT NOT NULL)
                """);
            s.execute("CREATE INDEX IF NOT EXISTS choice_history ON choice(characterId,occurredAt,eventId)");
        }
    }

    private Connection open() throws SQLException {
        var config = new java.util.Properties();
        config.setProperty("busy_timeout", "15000");
        return DriverManager.getConnection(url, config);
    }

    void bind(String character, String issuer, String subject) throws SQLException {
        if (character.isBlank() || subject.isBlank()) throw new IllegalArgumentException("Empty ownership identifier");
        try (var db = open(); var insert = db.prepareStatement("""
                INSERT INTO owner(characterId,issuer,subject) VALUES (?,?,?)
                ON CONFLICT(characterId) DO UPDATE SET subject=excluded.subject
                WHERE owner.issuer=excluded.issuer AND owner.subject=excluded.subject
                """)) {
            insert.setString(1,character); insert.setString(2,issuer); insert.setString(3,subject);
            if (insert.executeUpdate() == 0) throw new IllegalArgumentException("Character already has another owner");
        }
    }

    void record(Choice choice) throws SQLException {
        try (var db = open()) {
            db.setAutoCommit(false);
            try (var insert = db.prepareStatement("""
                    INSERT INTO choice(eventId,occurredAt,characterId,sceneId,sceneVersion,choiceId,choiceLabel,beat,destinationSceneId)
                    VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT(eventId) DO NOTHING
                    """)) {
                var values = List.of(choice.eventId(), choice.occurredAt(), choice.characterId(), choice.sceneId(),
                        choice.sceneVersion().toString(), choice.choiceId(), choice.choiceLabel(), choice.beat(), choice.destinationSceneId());
                for (int i=0; i<values.size(); i++) insert.setString(i+1, values.get(i));
                if (insert.executeUpdate() == 0) {
                    try (var find = db.prepareStatement("SELECT * FROM choice WHERE eventId=?")) {
                        find.setString(1, choice.eventId());
                        try (var rows = find.executeQuery()) {
                            if (!rows.next() || !read(rows).equals(choice)) throw new IllegalArgumentException("Conflicting event ID");
                        }
                    }
                }
                db.commit();
            } catch (SQLException | RuntimeException e) {
                db.rollback();
                throw e;
            }
        }
    }

    List<Choice> choices(String issuer, String subject, int limit, int offset) throws SQLException {
        try (var db = open(); var query = db.prepareStatement("""
                SELECT c.* FROM choice c JOIN owner o USING(characterId) WHERE o.issuer=? AND o.subject=?
                ORDER BY c.occurredAt,c.eventId LIMIT ? OFFSET ?
                """)) {
            query.setString(1, issuer); query.setString(2, subject);
            query.setInt(3, limit); query.setInt(4, offset);
            var results = new ArrayList<Choice>();
            try (var rows = query.executeQuery()) { while (rows.next()) results.add(read(rows)); }
            return results;
        }
    }

    private Choice read(ResultSet r) throws SQLException {
        return new Choice(r.getString("eventId"), r.getString("occurredAt"), r.getString("characterId"), r.getString("sceneId"),
                new BigInteger(r.getString("sceneVersion")), r.getString("choiceId"), r.getString("choiceLabel"),
                r.getString("beat"), r.getString("destinationSceneId"));
    }
}
