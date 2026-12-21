package com.p2p.client.ui.social.component;

import com.p2p.client.ui.social.SocialWindow;
import com.p2p.client.ui.social.model.PendingMessage;
import com.p2p.client.ui.social.service.RequestService;
import com.p2p.client.ui.AppIcon;
import com.p2p.client.ui.Theme;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import static com.p2p.client.ui.social.Values.id;
import static com.p2p.client.ui.social.Values.map;
import static com.p2p.client.ui.social.Values.num;
import static com.p2p.client.ui.social.Values.str;
import static com.p2p.client.ui.social.Values.time;

/** Renders conversation history, attachments, moderation warnings and pending sends. */
public final class MessageRenderer {
    private final SocialWindow app;

    public MessageRenderer(SocialWindow app) {
        this.app = app;
    }

    public void renderMessages(boolean bottom) {
        if (app.chatView().chatMessages() == null) return;
        JScrollBar bar = app.chatView().chatScroll().getVerticalScrollBar();
        int old = bar.getValue(), height = bar.getMaximum();
        boolean nearBottom = old + bar.getVisibleAmount() >= height - 40;

        app.chatView().chatMessages().removeAll();
        List<Map<String, Object>> sorted = new ArrayList<>(app.chat().messages().values());
        sorted.sort(Comparator.comparingLong(m -> num(m, "conversationSeq", "seq")));

        for (Map<String, Object> m : sorted) {
            boolean mine = num(m, "senderId") == id(app.session().currentUser(), "user");
            JPanel row = new JPanel(new BorderLayout());
            row.setOpaque(false);
            row.setBorder(new EmptyBorder(3, 4, 3, 4));

            String sender = str(m, "senderName", "displayName");
            if (sender.isBlank()) sender = mine ? "Bạn" : "Người gửi #" + num(m, "senderId");
            String statusStr = str(m, "status");
            String timeStr = time(m);

            // Xử lý tệp đính kèm và kiểm duyệt AI
            Map<String, Object> attachment = map(m.get("media"));
            if (attachment.isEmpty()) attachment = map(m.get("attachment"));
            String mid = str(m, "mediaId");
            if (mid.isBlank()) mid = str(attachment, "mediaId", "id");
            String mediaId = mid;
            String fileName = str(attachment, "fileName", "originalName");
            if (fileName.isBlank()) fileName = str(m, "fileName");
            String suggestedName = fileName;
            Map<String, Object> review = map(attachment.get("moderation"));
            boolean isImage = str(attachment, "mimeType").startsWith("image/");
            String modStatus = str(review, "status");

            String rawContent = str(m, "content");
            boolean hasText = !rawContent.isBlank() && !rawContent.equals(suggestedName);

            // Container nội dung tin nhắn
            JPanel bubbleBox = new JPanel();
            bubbleBox.setOpaque(false);
            bubbleBox.setLayout(new BoxLayout(bubbleBox, BoxLayout.Y_AXIS));

            if (!mine) {
                JLabel nameLabel = new JLabel(sender);
                nameLabel.setFont(Theme.font(Font.BOLD, 12));
                nameLabel.setForeground(Theme.PRIMARY_LIGHT);
                nameLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
                bubbleBox.add(nameLabel);
                bubbleBox.add(Box.createVerticalStrut(4));
            }

            // 1. Nếu là Hình ảnh: Hiển thị trực tiếp (CLEAR) hoặc Làm mờ (WARNING)
            if (isImage && !mediaId.isBlank()) {
                if ("BLOCKED".equals(modStatus)) {
                    // Thẻ BỊ CHẶN do vi phạm chính sách
                    JPanel blockedCard = Theme.roundedPanel(new Color(239, 68, 68, 35), 10);
                    blockedCard.setBorder(BorderFactory.createCompoundBorder(
                            BorderFactory.createLineBorder(Theme.DANGER, 1),
                            new EmptyBorder(8, 10, 8, 10)
                    ));
                    blockedCard.setLayout(new BorderLayout(6, 4));
                    JLabel blockedLabel = new JLabel("⊘ Ảnh bị chặn do vi phạm chính sách an toàn");
                    blockedLabel.setFont(Theme.font(Font.BOLD, 12));
                    blockedLabel.setForeground(Theme.DANGER);
                    blockedCard.add(blockedLabel, BorderLayout.CENTER);
                    blockedCard.setAlignmentX(Component.LEFT_ALIGNMENT);
                    bubbleBox.add(blockedCard);
                } else {
                    // WARNING stays masked until the preview flow confirms access.
                    boolean isWarning = "WARNING".equals(modStatus);
                    Theme.PhotoBubble photoBubble = new Theme.PhotoBubble(isWarning, 16);
                    photoBubble.setClickAction(() -> app.media().preview(app, mediaId));
                    photoBubble.setAlignmentX(Component.LEFT_ALIGNMENT);

                    if (!isWarning) {
                        Object directIcon = attachment.get("thumbnailIcon");
                        if (directIcon instanceof ImageIcon icon) {
                            photoBubble.setImage(icon.getImage());
                        } else {
                            app.thumbnails().load(mediaId, 320, icon -> {
                                if (icon != null) {
                                    photoBubble.setImage(icon.getImage());
                                    app.chatView().chatMessages().revalidate();
                                    app.chatView().chatMessages().repaint();
                                }
                            });
                        }
                    }
                    bubbleBox.add(photoBubble);
                }
            }

            // 2. Nếu có văn bản (caption hoặc tin nhắn văn bản thông thường)
            if (hasText) {
                if (isImage) bubbleBox.add(Box.createVerticalStrut(6));
                JTextArea bodyText = app.ui().readable(rawContent);
                bodyText.setForeground(Theme.TEXT);
                bodyText.setAlignmentX(Component.LEFT_ALIGNMENT);
                bubbleBox.add(bodyText);
            }

            // 3. Nếu là Tệp đính kèm thông thường (PDF, zip, docx...)
            if (!mid.isBlank() && !isImage) {
                JPanel attachCard = Theme.roundedPanel(Theme.FILE_CARD, 10);
                attachCard.setBorder(new EmptyBorder(8, 10, 8, 10));
                attachCard.setLayout(new BorderLayout(8, 0));
                JLabel fileIcon = new JLabel(new AppIcon(AppIcon.Type.FILE, Theme.PRIMARY_LIGHT, 24));
                attachCard.add(fileIcon, BorderLayout.WEST);

                JButton dlBtn = Theme.primaryButton("Tải tệp · " + (suggestedName.isBlank() ? "#" + mediaId : suggestedName));
                dlBtn.addActionListener(e -> app.media().download(app, mediaId, suggestedName));
                attachCard.add(dlBtn, BorderLayout.CENTER);
                attachCard.setAlignmentX(Component.LEFT_ALIGNMENT);
                bubbleBox.add(attachCard);
            }

            // 4. Thời gian gửi & Trạng thái đã nhận / đã đọc
            JPanel metaRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
            metaRow.setOpaque(false);
            metaRow.setAlignmentX(Component.LEFT_ALIGNMENT);
            JLabel timeLabel = new JLabel(app.conversations().formatRelativeTime(timeStr));
            timeLabel.setFont(Theme.font(Font.PLAIN, 10));
            timeLabel.setForeground(mine ? new Color(210, 220, 255) : Theme.MUTED);
            metaRow.add(timeLabel);

            if (mine) {
                JLabel statusIcon = new JLabel(switch (statusStr) {
                    case "READ" -> new AppIcon(AppIcon.Type.DOUBLE_CHECK, new Color(52, 211, 153), 13);
                    case "DELIVERED" -> new AppIcon(AppIcon.Type.DOUBLE_CHECK, new Color(200, 210, 230), 13);
                    default -> new AppIcon(AppIcon.Type.CHECK, new Color(180, 190, 220), 13);
                });
                statusIcon.setToolTipText(messageStatus(statusStr));
                metaRow.add(statusIcon);
            }
            bubbleBox.add(Box.createVerticalStrut(2));
            bubbleBox.add(metaRow);

            // Modern Bubble Panel
            boolean isPurePhoto = isImage && !hasText && !"BLOCKED".equals(modStatus);
            Theme.BubblePanel bubble = new Theme.BubblePanel(
                    isPurePhoto ? new Color(0, 0, 0, 0) : (mine ? Theme.BUBBLE_SELF : Theme.BUBBLE_PEER),
                    mine, 16
            );
            bubble.setLayout(new BorderLayout());
            bubble.setBorder(new EmptyBorder(isPurePhoto ? 0 : 8, isPurePhoto ? 0 : 12, isPurePhoto ? 0 : 8, isPurePhoto ? 0 : 12));
            bubble.add(bubbleBox, BorderLayout.CENTER);

            if (!mine) {
                JPanel peerRow = new JPanel(new BorderLayout(8, 0));
                peerRow.setOpaque(false);
                JPanel avBox = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
                avBox.setOpaque(false);
                avBox.add(new Theme.Avatar(sender, 28, false, false));
                peerRow.add(avBox, BorderLayout.WEST);
                peerRow.add(bubble, BorderLayout.CENTER);
                row.add(peerRow, BorderLayout.WEST);
            } else {
                row.add(bubble, BorderLayout.EAST);
            }

            app.chatView().chatMessages().add(row);
            app.chatView().chatMessages().add(Box.createVerticalStrut(6));
        }

        // Pending messages
        for (PendingMessage pending : app.chat().pendingMessages().values()) {
            if (pending.conversationId == app.chat().activeConversation()) {
                JPanel row = new JPanel(new BorderLayout());
                row.setOpaque(false);
                row.setBorder(new EmptyBorder(3, 4, 3, 4));

                Theme.BubblePanel bubble = new Theme.BubblePanel(new Color(60, 64, 80), true, 14);
                bubble.setLayout(new BorderLayout(6, 6));
                bubble.setBorder(new EmptyBorder(8, 14, 8, 14));

                JLabel pendingMeta = new JLabel("Bạn · " + pending.status(), new AppIcon(AppIcon.Type.CLOCK, Theme.MUTED, 12), SwingConstants.LEFT);
                pendingMeta.setFont(Theme.font(Font.PLAIN, 11));
                pendingMeta.setForeground(Theme.MUTED);
                bubble.add(pendingMeta, BorderLayout.NORTH);

                JTextArea bodyText = app.ui().readable(pending.content);
                bodyText.setForeground(Theme.TEXT);
                bubble.add(bodyText, BorderLayout.CENTER);

                if (!"Đang gửi…".equals(pending.status())) {
                    JButton retry = Theme.ghostButton("Thử lại tin nhắn này");
                    retry.addActionListener(e -> app.messaging().retryMessage(pending));
                    bubble.add(retry, BorderLayout.SOUTH);
                }
                row.add(bubble, BorderLayout.EAST);
                app.chatView().chatMessages().add(row);
            }
        }

        if (app.chatView().chatMessages().getComponentCount() == 0) {
            JPanel emptyChat = app.ui().vertical();
            emptyChat.setOpaque(false);
            emptyChat.setBorder(new EmptyBorder(40, 20, 20, 20));
            JLabel emptyIcon = new JLabel(new AppIcon(AppIcon.Type.CHAT, Theme.MUTED, 40));
            emptyIcon.setAlignmentX(Component.CENTER_ALIGNMENT);
            JLabel emptyLabel = new JLabel("Chưa có tin nhắn trong cuộc trò chuyện này");
            emptyLabel.setFont(Theme.font(Font.PLAIN, 14));
            emptyLabel.setForeground(Theme.MUTED);
            emptyLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
            JLabel emptySub = new JLabel("Hãy gửi lời chào đầu tiên! 👋");
            emptySub.setFont(Theme.font(Font.PLAIN, 12));
            emptySub.setForeground(Theme.PRIMARY_LIGHT);
            emptySub.setAlignmentX(Component.CENTER_ALIGNMENT);

            emptyChat.add(emptyIcon);
            emptyChat.add(Box.createVerticalStrut(8));
            emptyChat.add(emptyLabel);
            emptyChat.add(Box.createVerticalStrut(4));
            emptyChat.add(emptySub);
            app.chatView().chatMessages().add(emptyChat);
        }

        app.chatView().chatMessages().revalidate();
        app.chatView().chatMessages().repaint();
        RequestService.invoke(() -> {
            if (bottom || nearBottom) bar.setValue(bar.getMaximum());
            else bar.setValue(old + Math.max(0, bar.getMaximum() - height));
        });
    }

    private String messageStatus(String status) {
        return switch (status) {
            case "READ" -> "Đã đọc";
            case "DELIVERED" -> "Đã nhận";
            case "STORED" -> "Đã lưu trên máy chủ";
            default -> status.isBlank() ? "Đã lưu trên máy chủ" : status;
        };
    }
}
