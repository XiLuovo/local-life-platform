package com.sky.websocket;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.websocket.RemoteEndpoint;
import javax.websocket.SendHandler;
import javax.websocket.Session;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSocketServerTest {

    private final WebSocketServer server = new WebSocketServer();
    private Map<String, Session> sessions;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void clearSessions() {
        sessions = (Map<String, Session>) ReflectionTestUtils.getField(server, "sessionMap");
        sessions.clear();
    }

    @AfterEach
    void removeSessions() {
        sessions.clear();
    }

    @Test
    void delayedCloseCannotRemoveReplacementConnection() {
        Session oldSession = sessionWithAsyncRemote();
        Session replacement = sessionWithAsyncRemote();

        server.onOpen(oldSession, "admin-1");
        server.onOpen(replacement, "admin-1");
        server.onClose(oldSession, "admin-1");

        assertSame(replacement, sessions.get("admin-1"));
    }

    @Test
    void broadcastsUsingAsyncRemoteInsteadOfBlockingBasicRemote() {
        Session session = sessionWithAsyncRemote();
        RemoteEndpoint.Async remote = session.getAsyncRemote();
        when(session.isOpen()).thenReturn(true);
        server.onOpen(session, "admin-2");

        server.sendToAllClient("new order");

        verify(remote).sendText(eq("new order"), any(SendHandler.class));
        verify(session, never()).getBasicRemote();
    }

    @Test
    void closedSessionsAreSkipped() {
        Session session = sessionWithAsyncRemote();
        when(session.isOpen()).thenReturn(false);
        server.onOpen(session, "admin-3");
        clearInvocations(session);

        server.sendToAllClient("new order");

        verify(session, never()).getAsyncRemote();
    }

    private static Session sessionWithAsyncRemote() {
        Session session = mock(Session.class);
        when(session.getAsyncRemote()).thenReturn(mock(RemoteEndpoint.Async.class));
        return session;
    }
}
