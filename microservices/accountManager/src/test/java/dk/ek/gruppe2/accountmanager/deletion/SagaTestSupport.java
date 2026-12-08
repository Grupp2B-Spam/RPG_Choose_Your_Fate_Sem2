package dk.ek.gruppe2.accountmanager.deletion;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.UUID;

/**
 * Stand-ins for the three participants and for Keycloak.
 *
 * <p>They are not mocks that return whatever the test says. Each one keeps the rows it was
 * told to mark, refuses to unmark or purge rows belonging to a different saga, and can be
 * made to fail on one operation — so a test that claims compensation ran has to show the
 * participant actually released what it was holding.
 */
@TestConfiguration
class SagaTestSupport {

    @Bean
    Clock deletionClock() {
        return new MutableClock(Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Bean
    IdentityAdmin identityAdmin() {
        return new StubIdentityAdmin();
    }

    @Bean
    DeletionParticipant characterManagerStub() {
        return new StubParticipant(Participant.CHARACTER_MANAGER);
    }

    @Bean
    DeletionParticipant storyPathManagerStub() {
        return new StubParticipant(Participant.STORY_PATH_MANAGER);
    }

    @Bean
    DeletionParticipant recapManagerStub() {
        return new StubParticipant(Participant.RECAP_MANAGER);
    }

    /** A clock a test can move, so "after the grace period" is a statement, not a wait. */
    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration amount) {
            now = now.plus(amount);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    static final class StubIdentityAdmin implements IdentityAdmin {
        final List<String> calls = new CopyOnWriteArrayList<>();
        private final Set<String> disabled = ConcurrentHashMap.newKeySet();
        private final Set<String> deleted = ConcurrentHashMap.newKeySet();
        volatile boolean failDisable;
        volatile boolean failEnable;
        volatile boolean failDelete;

        @Override
        public void disable(String subject) {
            calls.add("disable");
            if (failDisable) {
                throw new IdentityAdminException("stub refuses to disable");
            }
            disabled.add(subject);
        }

        @Override
        public void enable(String subject) {
            calls.add("enable");
            if (failEnable) {
                throw new IdentityAdminException("stub refuses to enable");
            }
            disabled.remove(subject);
        }

        @Override
        public void delete(String subject) {
            calls.add("delete");
            if (failDelete) {
                throw new IdentityAdminException("stub refuses to delete");
            }
            deleted.add(subject);
            disabled.remove(subject);
        }

        boolean isDisabled(String subject) {
            return disabled.contains(subject);
        }

        boolean isDeleted(String subject) {
            return deleted.contains(subject);
        }

        void reset() {
            calls.clear();
            disabled.clear();
            deleted.clear();
            failDisable = false;
            failEnable = false;
            failDelete = false;
        }
    }

    /**
     * Holds rows, and holds them under a saga id. Unmark and purge touch only the rows the
     * saga in the command marked, which is what makes the flag a lock rather than a flag.
     */
    static final class StubParticipant implements DeletionParticipant {
        private final Participant name;
        final List<String> calls = new CopyOnWriteArrayList<>();
        /** characterId to the saga currently holding it; absent means visible to reads. */
        final Map<Integer, UUID> locks = new ConcurrentHashMap<>();
        final Set<Integer> rows = new LinkedHashSet<>();
        volatile boolean failMark;
        /** Marks the rows and then fails: a participant whose answer was lost in transit. */
        volatile boolean loseMarkResponse;
        volatile boolean failUnmark;
        volatile boolean failPurge;

        StubParticipant(Participant name) {
            this.name = name;
        }

        @Override
        public Participant name() {
            return name;
        }

        @Override
        public MarkResult mark(Command command) {
            calls.add("mark");
            if (failMark) {
                throw new ParticipantException(name + " stub refuses to mark");
            }
            var targets = targets(command);
            for (Integer row : targets) {
                locks.putIfAbsent(row, command.sagaId());
            }
            if (loseMarkResponse) {
                throw new ParticipantException(name + " stub marked its rows and then lost the answer");
            }
            return new MarkResult(List.copyOf(targets), targets.size());
        }

        @Override
        public void unmark(Command command) {
            calls.add("unmark");
            if (failUnmark) {
                throw new ParticipantException(name + " stub refuses to unmark");
            }
            locks.entrySet().removeIf(entry -> entry.getValue().equals(command.sagaId()));
        }

        @Override
        public PurgeResult purge(Command command) {
            calls.add("purge");
            if (failPurge) {
                throw new ParticipantException(name + " stub refuses to purge");
            }
            var removed = locks.entrySet().stream()
                    .filter(entry -> entry.getValue().equals(command.sagaId()))
                    .map(Map.Entry::getKey).toList();
            removed.forEach(locks::remove);
            rows.removeAll(removed);
            return new PurgeResult(removed.size());
        }

        /**
         * CharacterManager finds its own rows from the subject; the other two are told
         * which characters to act on, because nothing in them is keyed by owner.
         */
        private List<Integer> targets(Command command) {
            if (!command.characterIds().isEmpty()) {
                return command.characterIds().stream().filter(rows::contains).toList();
            }
            return name == Participant.CHARACTER_MANAGER ? new ArrayList<>(rows) : List.of();
        }

        /** What a normal read would see: rows not held by an unfinished saga. */
        Set<Integer> visibleRows() {
            var visible = new LinkedHashSet<>(rows);
            visible.removeAll(locks.keySet());
            return visible;
        }

        void seed(Integer... characterIds) {
            rows.addAll(List.of(characterIds));
        }

        void reset() {
            calls.clear();
            locks.clear();
            rows.clear();
            failMark = false;
            loseMarkResponse = false;
            failUnmark = false;
            failPurge = false;
        }
    }
}
