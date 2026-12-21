package com.p2p.client.ui.social;

import com.p2p.client.ui.social.component.PagedListPanel;
import com.p2p.common.social.WireMessage;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static com.p2p.client.ui.social.Values.*;
import static org.junit.jupiter.api.Assertions.*;

/** Swing actions backed by framed requests and controlled responses, without a live account. */
class SocialFeatureTest {
    private TransportStub transport;
    private SocialWindow window;

    @BeforeEach void connect() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        transport = new TransportStub();
        window = edt(() -> {
            SocialWindow app = new SocialWindow();
            app.session().setClient(transport.client);
            app.session().setCurrentUser(of("id", 7L));
            app.session().setAuthenticated(true);
            return app;
        });
    }

    @AfterEach void close() throws Exception {
        if (window != null) edt(() -> { window.shutdown(); window.dispose(); return null; });
        if (transport != null) transport.close();
    }

    @Test void searchAndClickFriendButtonTargetsTheSelectedAccount() throws Exception {
        JTabbedPane tabs = edt(() -> {
            window.people().showPeople();
            return find(window.body(), JTabbedPane.class, null);
        });
        Set<String> kinds = new HashSet<>();
        for (int i = 0; i < 3; i++) {
            WireMessage request = transport.take();
            assertEquals("RELATION_LIST", request.getType());
            kinds.add(str(request.getPayload(), "kind"));
            transport.send(WireMessage.response(request, of("items", List.of())));
        }
        assertEquals(Set.of("FRIENDS", "INCOMING", "OUTGOING"), kinds);
        edt(() -> {
            tabs.setSelectedIndex(tabs.indexOfTab("Tìm người"));
            find(tabs, JTextField.class, null).setText("  bob  ");
            find(tabs, JButton.class, "Tìm kiếm").doClick(0);
            return null;
        });
        WireMessage search = transport.take();
        assertEquals("USER_SEARCH", search.getType());
        assertEquals("bob", search.getPayload().get("query"));
        transport.send(WireMessage.response(search, of("items", List.of(of("userId", 42L, "username", "bob")))));
        JButton add = null;
        for (int i = 0; i < 150 && add == null; i++) {
            Thread.sleep(20);
            add = edt(() -> find(tabs, JButton.class, "Kết bạn"));
        }
        assertNotNull(add);
        JButton clicked = add;
        edt(() -> { clicked.doClick(0); assertFalse(clicked.isEnabled()); return null; });
        WireMessage invite = transport.take();
        assertEquals("FRIEND_REQUEST", invite.getType());
        assertEquals(42, num(invite.getPayload(), "targetUserId"));
        assertNotNull(invite.getIdempotencyKey());
        // End the session before closing the transport so its late result cannot open a dialog.
        edt(() -> { window.sessions().clearSession(); return null; });
    }

    @Test void invitationCommandsKeepVersionAndFinishOnEdt() throws Exception {
        for (String type : List.of("FRIEND_ACCEPT", "FRIEND_REJECT", "FRIEND_CANCEL")) {
            CompletableFuture<Boolean> result = new CompletableFuture<>();
            Runnable done = () -> result.complete(SwingUtilities.isEventDispatchThread());
            edt(() -> {
                switch (type) {
                    case "FRIEND_ACCEPT" -> window.friends().accept(8, 3, done);
                    case "FRIEND_REJECT" -> window.friends().reject(8, 3, done);
                    default -> window.friends().cancel(8, 3, done);
                }
                return null;
            });
            WireMessage req = transport.take();
            assertEquals(type, req.getType());
            assertEquals(8, num(req.getPayload(), "relationId"));
            assertEquals(3, num(req.getPayload(), "expectedVersion"));
            assertFalse(result.isDone());
            transport.send(WireMessage.response(req, of()));
            assertTrue(result.get(3, TimeUnit.SECONDS));
        }
    }

    @Test void eventOnlyUpdatesTheCurrentRoomAndAcknowledgesOnce() throws Exception {
        edt(() -> {
            window.chat().openConversation(21, of());
            for (long room : List.of(30L, 21L)) {
                window.events().onEvent(WireMessage.event("MESSAGE_CREATED",
                        of("conversationId", room, "messageId", room, "conversationSeq", 4, "senderId", 9)));
            }
            assertEquals(Set.of(21L), window.chat().messages().keySet());
            return null;
        });
        WireMessage receipt = transport.take();
        assertEquals("MESSAGE_DELIVERED", receipt.getType());
        assertEquals(21, num(receipt.getPayload(), "conversationId"));
        assertEquals(4, num(receipt.getPayload(), "throughSeq"));
        transport.send(WireMessage.response(receipt, of()));
    }

    @Test void navigationInvalidatesLateListResults() throws Exception {
        PagedListPanel page = edt(() -> {
            PagedListPanel list = new PagedListPanel(window, "Test", "RELATION_LIST", of(), r -> new JPanel());
            window.setView("people", list.panel, () -> {});
            list.load(true);
            return list;
        });
        WireMessage req = transport.take();
        edt(() -> { window.setView("settings", new JPanel(), () -> {}); return null; });
        transport.send(WireMessage.response(req, of("items", List.of(of("userId", 7)))));
        window.workers().shutdown();
        assertTrue(window.workers().awaitTermination(3, TimeUnit.SECONDS));
        edt(() -> {
            assertEquals(0, page.list.getComponentCount());
            assertEquals("settings", window.view());
            return null;
        });
    }

    private static <T extends Component> T find(Container parent, Class<T> type, String label) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child) && (label == null || child instanceof JButton b && label.equals(b.getText())))
                return type.cast(child);
            if (child instanceof Container nested) {
                T match = find(nested, type, label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static <T> T edt(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }
}
