import argparse
import os
import sqlite3
from contextlib import closing
from datetime import datetime, timezone
from uuid import UUID


def connect():
    db = sqlite3.connect(os.environ.get("HISTORY_DB", "history.sqlite3"), timeout=15)
    db.row_factory = sqlite3.Row
    return db


def initialize():
    with closing(connect()) as db:
        db.execute("PRAGMA journal_mode=WAL")
        db.executescript("""
            CREATE TABLE IF NOT EXISTS owner (
                characterId TEXT PRIMARY KEY, issuer TEXT NOT NULL, subject TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS owner_player ON owner(issuer, subject);
            CREATE TABLE IF NOT EXISTS choice (
                eventId TEXT PRIMARY KEY, occurredAt TEXT NOT NULL, characterId TEXT NOT NULL,
                sceneId TEXT NOT NULL, sceneVersion TEXT NOT NULL, choiceId TEXT NOT NULL,
                choiceLabel TEXT NOT NULL, beat TEXT NOT NULL, destinationSceneId TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS choice_history ON choice(characterId, occurredAt, eventId);
        """)


def parse_event(event):
    if not isinstance(event, dict) or event.get("eventType") != "player-choice.made":
        raise ValueError("unexpected event type")
    if type(event.get("schemaVersion")) is not int or event["schemaVersion"] != 1:
        raise ValueError("unsupported schema version")
    p = event.get("payload")
    if not isinstance(p, dict):
        raise ValueError("missing payload")

    def string(obj, key):
        value = obj.get(key)
        if not isinstance(value, str):
            raise ValueError(key)
        return value

    def identifier(key):
        value = p.get(key)
        if type(value) not in (int, str):
            raise ValueError(key)
        return str(value)

    stamp = datetime.fromisoformat(string(event, "occurredAt"))
    if stamp.tzinfo is None:
        raise ValueError("missing timezone")
    if type(p.get("sceneVersion")) is not int or p["sceneVersion"] < 1:
        raise ValueError("sceneVersion")
    return (str(UUID(string(event, "eventId"))), stamp.astimezone(timezone.utc).isoformat(timespec="microseconds"),
            string(p, "characterId"), identifier("sceneId"), str(p["sceneVersion"]), identifier("choiceId"),
            string(p, "choiceLabel"), string(p, "beat"), identifier("destinationSceneId"))


def record(row):
    with closing(connect()) as db, db:
        db.execute("""INSERT INTO choice VALUES (?,?,?,?,?,?,?,?,?)
                      ON CONFLICT(eventId) DO NOTHING""", row)
        saved = db.execute("SELECT * FROM choice WHERE eventId=?", (row[0],)).fetchone()
        if tuple(saved) != row:
            raise ValueError("event ID reused with different content")


def bind(character, issuer, subject):
    with closing(connect()) as db, db:
        db.execute("INSERT INTO owner VALUES(?,?,?) ON CONFLICT(characterId) DO NOTHING",
                   (character, issuer, subject))
        saved = db.execute("SELECT issuer, subject FROM owner WHERE characterId=?", (character,)).fetchone()
        if tuple(saved) != (issuer, subject):
            raise ValueError("character already belongs to another player")


def choices(issuer, subject, limit, offset):
    with closing(connect()) as db:
        return [dict(row) for row in db.execute("""
            SELECT c.* FROM choice c JOIN owner o USING(characterId)
            WHERE o.issuer=? AND o.subject=?
            ORDER BY c.occurredAt, c.eventId LIMIT ? OFFSET ?
        """, (issuer, subject, limit, offset))]


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Associate a permanent character ID with its verified owner")
    parser.add_argument("character")
    parser.add_argument("subject", help="Keycloak sub")
    args = parser.parse_args()
    initialize()
    bind(args.character, os.environ["KEYCLOAK_ISSUER"], args.subject)
