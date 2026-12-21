package com.p2p.client.ui.social.component;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.service.RequestService;
import com.p2p.client.network.social.SocialClient;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;
import static com.p2p.client.ui.social.Values.bool;
import static com.p2p.client.ui.social.Values.rows;
import static com.p2p.client.ui.social.Values.str;

/** Cursor-based list. Epoch and view generation protect against stale callbacks. */
public final class PagedListPanel {
    private final SocialWindow app;
    public final JPanel panel = new JPanel(new BorderLayout(12, 12));
    public final JPanel list;
    public final JLabel status;
    public final JButton more;
    final String type;
    private final Map<String, Object> base;
    final Function<Map<String, Object>, JComponent> render;
    private Consumer<List<Map<String, Object>>> onPage = items -> {};
    private String cursor;
    private boolean loading;
    private int epoch;

    public PagedListPanel(SocialWindow app, String title, String type, Map<String, Object> base, Function<Map<String, Object>, JComponent> render, Component... actions) {
        this.app = app;
        list = app.ui().vertical();
        status = app.ui().label("Đang tải…", false);
        this.type = type;
        this.base = base;
        this.render = render;
        panel.setBackground(Theme.CHAT_BACKGROUND);
        panel.add(app.ui().titled(title, actions), BorderLayout.NORTH);
        list.setBorder(new EmptyBorder(4, 24, 16, 24));
        panel.add(app.ui().scroll(list), BorderLayout.CENTER);
        more = Theme.ghostButton("Tải thêm");
        more.addActionListener(e -> load(false));
        panel.add(app.ui().horizontal(status, app.ui().button("Làm mới", () -> load(true)), more), BorderLayout.SOUTH);
    }

    public void onPage(Consumer<List<Map<String, Object>>> listener) {
        onPage = listener;
    }

    public void load(boolean reset) {
        if (loading) return;
        if ("USER_SEARCH".equals(type) && str(base, "query").trim().length() < 2) {
            status.setText("Nhập ít nhất 2 ký tự để tìm người.");
            return;
        }
        loading = true;
        more.setEnabled(false);
        int token = ++epoch;
        long session = app.generation();
        if (reset) {
            cursor = null;
            list.removeAll();
            status.setText("Đang tải…");
        }
        Map<String, Object> request = new LinkedHashMap<>(base);
        request.put("limit", 20);
        if (cursor != null && !cursor.isBlank()) request.put("cursor", cursor);
        SocialClient requestedClient = app.session().client();
        CompletableFuture.supplyAsync(() -> app.requests().blocking(requestedClient, type, request, null), app.workers()).whenComplete((result, error) -> RequestService.invoke(() -> {
            if (token != epoch || session != app.generation()) return;
            loading = false;
            if (error != null) {
                status.setText("Không tải được · bấm Làm mới");
                more.setEnabled(true);
                app.ui().showError(error);
                return;
            }
            if (list.getComponentCount() >= 120) list.removeAll();
            List<Map<String, Object>> items = rows(result.get("items"));
            for (Map<String, Object> row : items) {
                JComponent rendered = render.apply(row);
                rendered.setAlignmentX(Component.LEFT_ALIGNMENT);
                rendered.setMaximumSize(new Dimension(Integer.MAX_VALUE, rendered.getPreferredSize().height));
                list.add(rendered);
                list.add(Box.createVerticalStrut(10));
            }
            if (!items.isEmpty()) onPage.accept(items);
            cursor = str(result, "nextCursor");
            more.setEnabled(bool(result, "hasMore") || !cursor.isBlank());
            status.setText(items.isEmpty() && list.getComponentCount() == 0 ? "Chưa có nội dung." : "Đã tải " + items.size() + " mục");
            list.revalidate();
            list.repaint();
        }));
    }

    public void setFilter(String name, Object value) {
        base.put(name, value);
    }
}
