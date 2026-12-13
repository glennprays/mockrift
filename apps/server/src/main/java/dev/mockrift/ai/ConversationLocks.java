package dev.mockrift.ai;

import com.zaxxer.hikari.HikariDataSource;
import dev.mockrift.shared.api.ApiException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * One writer per conversation (ADR-0018). A PostgreSQL session advisory lock, keyed by the conversation id, is held on
 * a dedicated autocommit connection for the length of a turn or a decision, so no transaction stays open across a
 * provider call and the lock cannot expire while work runs. If the process dies, PostgreSQL drops the lock with the
 * connection. A connection whose unlock fails is evicted from the pool, never handed to another caller still holding
 * the lock. The number of turns holding a connection at once is bounded so turns cannot starve the pool.
 */
@Component
class ConversationLocks {

  /** Two-key advisory locks; this class id keeps them apart from every other lock in the database. */
  private static final int NAMESPACE = 0x4d524147; // "MRAG"
  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ConversationLocks.class);

  private final DataSource dataSource;
  private final Semaphore turns;

  ConversationLocks(DataSource dataSource, @Value("${mockrift.agent.max-concurrent-turns:4}") int maxConcurrentTurns) {
    this.dataSource = dataSource;
    this.turns = new Semaphore(Math.max(1, maxConcurrentTurns));
  }

  /** Runs {@code body} as the only writer of the conversation, or answers 409 without running it. */
  <T> T withLock(UUID conversationId, Supplier<T> body) {
    if (!turns.tryAcquire()) {
      throw ApiException.conflict("AGENT_BUSY", "The agent is busy with other conversations. Try again in a moment.");
    }
    try {
      return locked(conversationId, body).orElseThrow(() -> ApiException.conflict("CONVERSATION_BUSY",
          "The agent is still working on this conversation. Wait for it to finish, then try again."));
    } finally {
      turns.release();
    }
  }

  /** Runs {@code body} only if no one else holds the conversation; empty when someone does. For short reconciliation. */
  <T> Optional<T> tryWithLock(UUID conversationId, Supplier<T> body) {
    return locked(conversationId, body);
  }

  private <T> Optional<T> locked(UUID conversationId, Supplier<T> body) {
    Connection conn;
    try {
      conn = dataSource.getConnection();
    } catch (SQLException e) {
      throw new IllegalStateException("could not open a database connection for the conversation lock", e);
    }
    boolean held = false;
    try {
      held = query(conn, "SELECT pg_try_advisory_lock(?, ?)", conversationId);
      return held ? Optional.ofNullable(body.get()) : Optional.empty();
    } catch (SQLException e) {
      throw new IllegalStateException("could not take the conversation lock", e);
    } finally {
      release(conn, held, conversationId);
    }
  }

  private void release(Connection conn, boolean held, UUID conversationId) {
    boolean clean = true;
    if (held) {
      try {
        clean = query(conn, "SELECT pg_advisory_unlock(?, ?)", conversationId);
      } catch (SQLException | RuntimeException e) {
        clean = false;
      }
    }
    if (!clean) {
      // The session may still hold the lock: close it for real so the lock goes with it.
      log.warn("conversation lock release failed; evicting the connection");
      evict(conn);
    }
    try {
      conn.close();
    } catch (SQLException e) {
      log.warn("closing the conversation lock connection failed", e);
    }
  }

  private void evict(Connection conn) {
    try {
      if (dataSource.isWrapperFor(HikariDataSource.class)) {
        dataSource.unwrap(HikariDataSource.class).evictConnection(conn);
      } else {
        conn.abort(Runnable::run);
      }
    } catch (SQLException | RuntimeException e) {
      log.warn("evicting the conversation lock connection failed", e);
    }
  }

  private static boolean query(Connection conn, String sql, UUID conversationId) throws SQLException {
    try (PreparedStatement ps = conn.prepareStatement(sql)) {
      ps.setInt(1, NAMESPACE);
      ps.setInt(2, conversationId.hashCode());
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() && rs.getBoolean(1);
      }
    }
  }
}
