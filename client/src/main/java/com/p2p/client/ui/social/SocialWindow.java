package com.p2p.client.ui.social;

import com.p2p.client.ui.social.component.MessageRenderer;
import com.p2p.client.ui.social.component.UiComponents;
import com.p2p.client.ui.social.controller.CallController;
import com.p2p.client.ui.social.controller.EventController;
import com.p2p.client.ui.social.controller.FriendController;
import com.p2p.client.ui.social.controller.MessageController;
import com.p2p.client.ui.social.controller.SessionController;
import com.p2p.client.ui.social.model.ChatState;
import com.p2p.client.ui.social.model.SessionState;
import com.p2p.client.ui.social.service.MediaTransfers;
import com.p2p.client.ui.social.service.RequestService;
import com.p2p.client.ui.social.service.ThumbnailCache;
import com.p2p.client.ui.social.view.AdminView;
import com.p2p.client.ui.social.view.AuthView;
import com.p2p.client.ui.social.view.ChatView;
import com.p2p.client.ui.social.view.ConversationListView;
import com.p2p.client.ui.social.view.GroupView;
import com.p2p.client.ui.social.view.NotificationsView;
import com.p2p.client.ui.social.view.PeopleView;
import com.p2p.client.ui.social.view.PostView;
import com.p2p.client.ui.social.view.ProfileView;
import com.p2p.client.ui.social.view.SettingsView;
import com.p2p.client.ui.social.view.ShellView;
import com.p2p.client.network.social.SocialClient;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;
import static com.p2p.client.ui.social.Values.str;

/** Owns the desktop window, wires feature classes and switches the visible panel. */
public final class SocialWindow extends JFrame {
    private final ExecutorService workers = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "social-ui-worker");
        t.setDaemon(true);
        return t;
    });
    private final JPanel root = new JPanel(new BorderLayout());
    private final JPanel body = new JPanel(new BorderLayout());
    private final SessionState session = new SessionState();
    private final ChatState chat = new ChatState();
    private final ThumbnailCache thumbnails = new ThumbnailCache();
    private final UiComponents ui = new UiComponents(this, thumbnails, this::media);
    private final RequestService requests = new RequestService(session, workers, ui, this);
    private final FriendController friends = new FriendController(requests);
    private final SessionController sessions = new SessionController(this);
    private final EventController events = new EventController(this);

    private final AuthView auth = new AuthView(this);
    private final ShellView shell = new ShellView(this);
    private final ConversationListView conversations = new ConversationListView(this);
    private final ChatView chatView = new ChatView(this);
    private final MessageController messaging = new MessageController(session, chat, requests, workers, chatView);
    private final MessageRenderer renderer = new MessageRenderer(this);
    private final PeopleView people = new PeopleView(this);
    private final GroupView groups = new GroupView(this);
    private final ProfileView profile = new ProfileView(this);
    private final SettingsView settings = new SettingsView(this);
    private final NotificationsView notifications = new NotificationsView(this);
    private final AdminView admin = new AdminView(this);
    private final PostView posts = new PostView(this);
    private MediaTransfers media = new MediaTransfers(() -> session.client(), ui::showError);
    private final CallController calls = new CallController(this, this::sendCallSignal,
            () -> str(session.currentUser(), "displayName"));
    private String view = "";
    private Runnable refreshCurrent = () -> {};
    private long generation;

    public MediaTransfers media() {
        return media;
    }

    public SocialWindow() {
        super("SafeChat · Nhắn tin TCP/UDP & Cảnh báo ảnh AI");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(1160, 780);
        setMinimumSize(new Dimension(1000, 620));
        setLocationRelativeTo(null);
        root.setBackground(Theme.APP_BACKGROUND);
        body.setBackground(Theme.CHAT_BACKGROUND);
        root.setBorder(new EmptyBorder(0, 0, 0, 0));
        setContentPane(root);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                shutdown();
                dispose();
            }
        });
        root.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) {
                shell.adaptShell();
            }
        });
        auth.showAuth(false);
        addWindowFocusListener(new WindowAdapter() {
            @Override public void windowGainedFocus(WindowEvent e) {
                if (session.authenticated() && chat.activeConversation() > 0) messaging.ackMessages();
            }
        });
    }

    void shutdown() {
        calls.reset();
        session.invalidateReconnect();
        session.setAuthenticated(false);
        SocialClient closing = session.client();
        session.setClient(null);
        events.stopTimers();
        conversations.stopRefresh();
        sessions.closeUdp();
        chatView.stopTyping();
        thumbnails.close();
        media.close();
        if (closing != null) closing.close();
        workers.shutdownNow();
    }

    public void setView(String name, JPanel panel, Runnable refresh) {
        generation++;
        view = name;
        String navView = switch (name) {
            case "chat" -> "conversations";
            case "profile" -> "people";
            default -> name;
        };
        shell.selectNavigation(navView);
        conversations.setRailVisible("conversations".equals(navView));
        chat.leaveConversation();
        body.removeAll();
        body.add(panel, BorderLayout.CENTER);
        refreshCurrent = refresh;
        body.revalidate();
        body.repaint();
    }

    private CompletableFuture<Map<String, Object>> sendCallSignal(Map<String, Object> payload) {
        SocialClient connection = session.client();
        if (!session.authenticated() || connection == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Chưa kết nối"));
        }
        return connection.request("CALL_SIGNAL", payload);
    }

    public void resetMedia() {
        media.close();
        media = new MediaTransfers(session::client, ui::showError);
    }

    public void refreshCurrent() { refreshCurrent.run(); }
    public String view() { return view; }
    public long generation() { return generation; }
    public void invalidateView() { generation++; }

    public ExecutorService workers() { return workers; }
    public JPanel root() { return root; }
    public JPanel body() { return body; }
    public SessionState session() { return session; }
    public ChatState chat() { return chat; }
    public ThumbnailCache thumbnails() { return thumbnails; }
    public UiComponents ui() { return ui; }
    public RequestService requests() { return requests; }
    public FriendController friends() { return friends; }
    public SessionController sessions() { return sessions; }
    public EventController events() { return events; }
    public AuthView auth() { return auth; }
    public ShellView shell() { return shell; }
    public ConversationListView conversations() { return conversations; }
    public ChatView chatView() { return chatView; }
    public MessageController messaging() { return messaging; }
    public MessageRenderer renderer() { return renderer; }
    public PeopleView people() { return people; }
    public GroupView groups() { return groups; }
    public ProfileView profile() { return profile; }
    public SettingsView settings() { return settings; }
    public NotificationsView notifications() { return notifications; }
    public AdminView admin() { return admin; }
    public PostView posts() { return posts; }
    public CallController calls() { return calls; }
}
