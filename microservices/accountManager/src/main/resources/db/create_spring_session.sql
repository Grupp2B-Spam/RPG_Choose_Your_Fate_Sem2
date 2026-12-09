-- Spring Session's own schema, kept here rather than letting the library create it.
--
-- The service already creates its tables from this directory with
-- spring.sql.init.mode=always, which runs on every start, so the DDL has to be
-- idempotent. Spring Session ships its MySQL schema with the indexes as separate
-- CREATE INDEX statements, and MySQL has no CREATE INDEX IF NOT EXISTS -- a second
-- start would fail. The indexes are therefore declared inside the table, which
-- CREATE TABLE IF NOT EXISTS covers. Same indexes, same names, same columns.
--
-- The cost of holding the schema here is that a Spring Session upgrade can change it
-- underneath us without anything failing loudly. The library's copy lives at
-- org/springframework/session/jdbc/schema-mysql.sql inside spring-session-jdbc; compare
-- against it when that dependency moves.

CREATE TABLE IF NOT EXISTS SPRING_SESSION (
    PRIMARY_ID            CHAR(36)     NOT NULL,
    SESSION_ID            CHAR(36)     NOT NULL,
    CREATION_TIME         BIGINT       NOT NULL,
    LAST_ACCESS_TIME      BIGINT       NOT NULL,
    MAX_INACTIVE_INTERVAL INT          NOT NULL,
    EXPIRY_TIME           BIGINT       NOT NULL,
    PRINCIPAL_NAME        VARCHAR(100),
    CONSTRAINT SPRING_SESSION_PK PRIMARY KEY (PRIMARY_ID),
    UNIQUE KEY SPRING_SESSION_IX1 (SESSION_ID),
    KEY SPRING_SESSION_IX2 (EXPIRY_TIME),
    KEY SPRING_SESSION_IX3 (PRINCIPAL_NAME)
) ENGINE = InnoDB
  ROW_FORMAT = DYNAMIC;

-- ATTRIBUTE_BYTES holds the serialized session attributes, which for this service means
-- the OAuth2AuthorizedClient: the access token, the refresh token and the OidcUser with
-- its claims. BLOB is what Spring Session's own schema uses and caps an attribute at
-- 64 KiB. That is the limit to raise to MEDIUMBLOB if a session ever outgrows it; the
-- failure would be a write error on login, not silent truncation.
CREATE TABLE IF NOT EXISTS SPRING_SESSION_ATTRIBUTES (
    SESSION_PRIMARY_ID CHAR(36)     NOT NULL,
    ATTRIBUTE_NAME     VARCHAR(200) NOT NULL,
    ATTRIBUTE_BYTES    BLOB         NOT NULL,
    CONSTRAINT SPRING_SESSION_ATTRIBUTES_PK PRIMARY KEY (SESSION_PRIMARY_ID, ATTRIBUTE_NAME),
    CONSTRAINT SPRING_SESSION_ATTRIBUTES_FK FOREIGN KEY (SESSION_PRIMARY_ID)
        REFERENCES SPRING_SESSION (PRIMARY_ID) ON DELETE CASCADE
) ENGINE = InnoDB
  ROW_FORMAT = DYNAMIC;
