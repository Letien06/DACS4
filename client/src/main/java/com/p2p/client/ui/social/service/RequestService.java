package com.p2p.client.ui.social.service;

import com.p2p.client.ui.social.component.UiComponents;
import com.p2p.client.ui.social.model.SessionState;
import com.p2p.client.network.social.RemoteException;
import com.p2p.client.network.social.SocialClient;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

/** Runs requests off the EDT. Only the originating connection may deliver the result to the UI. */
public final class RequestService {
    private final SessionState session;
    private final ExecutorService workers;
    private final UiComponents ui;
    private final JFrame owner;

    public RequestService(SessionState session, ExecutorService workers, UiComponents ui, JFrame owner) {
        this.session = session;
        this.workers = workers;
        this.ui = ui;
        this.owner = owner;
    }

    public static void invoke(Runnable r) { SwingUtilities.invokeLater(r); }

    public Map<String, Object> blocking(SocialClient c, String type, Map<String, Object> payload, String key) {
        if (c == null) throw new IllegalStateException("Chưa kết nối server");
        return (key == null ? c.request(type, payload) : c.request(type, payload, key)).join();
    }

    public void query(String type, Map<String, Object> payload, Consumer<Map<String, Object>> success) {
        command(type, payload, null, null, success, false);
    }

    public void mutate(String type, Map<String, Object> payload, JButton source, Consumer<Map<String, Object>> success) {
        command(type, payload, UUID.randomUUID().toString(), source == null ? ui.currentActionSource() : source, success, true);
    }

    public void command(String type, Map<String, Object> payload, String key, JButton source, Consumer<Map<String, Object>> success, boolean retry) {
        if (source != null) source.setEnabled(false);
        SocialClient expected = session.client();
        CompletableFuture.supplyAsync(() -> blocking(expected, type, payload, key), workers).whenComplete((result, error) -> invoke(() -> {
            if (source != null) source.setEnabled(session.authenticated() || type.startsWith("AUTH_"));
            if (session.client() != expected) return;
            if (error != null) {
                Throwable cause = unwrap(error);
                if (retry && (cause instanceof java.io.IOException || cause instanceof TimeoutException)) {
                    Object[] choices = {"Thử lại", "Đóng"};
                    int answer = JOptionPane.showOptionDialog(owner,
                            "Chưa nhận được phản hồi từ server. Thử lại ngay?\n" + friendly(cause),
                            "Kết nối gián đoạn", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, choices, choices[0]);
                    if (answer == 0) command(type, payload, key, source, success, true);
                    else ui.showError(cause);
                } else ui.showError(cause);
                return;
            }
            success.accept(result);
        }));
    }

    public static Throwable unwrap(Throwable t) {
        while ((t instanceof CompletionException || t instanceof ExecutionException) && t.getCause() != null) t = t.getCause();
        return t;
    }

    public static String friendly(Throwable error) {
        Throwable e = unwrap(error);
        if (e instanceof RemoteException remote) {
            String code = remote.getCode();
            return switch (code) {
                case "INVALID_CREDENTIALS" -> "Tên đăng nhập hoặc mật khẩu không chính xác.";
                case "ALREADY_SIGNED_IN" -> "Tài khoản đang đăng nhập trên thiết bị khác.";
                case "VERSION_CONFLICT" -> "Dữ liệu đã thay đổi trên server. Vui lòng làm mới lại.";
                case "NOT_FOUND" -> "Nội dung không tồn tại hoặc bạn không có quyền xem.";
                case "FRIENDSHIP_REQUIRED" -> "Cần kết bạn trước khi thực hiện thao tác này.";
                case "UNAUTHENTICATED" -> "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.";
                case "RATE_LIMITED" -> "Thao tác quá nhanh. Vui lòng chờ vài giây rồi thử lại.";
                case "USERNAME_TAKEN" -> "Tên đăng nhập này đã có người sử dụng.";
                case "ACCOUNT_SUSPENDED" -> "Tài khoản hiện đang bị tạm khóa bởi quản trị viên.";
                case "ACTION_FORBIDDEN" -> "Bạn không có quyền thực hiện thao tác này.";
                case "INVALID_STATE" -> "Trạng thái không hợp lệ. Vui lòng làm mới danh sách.";
                case "INVALID_REQUEST" -> "Dữ liệu gửi lên không hợp lệ. Kiểm tra lại thông tin.";
                case "INCOMING_REQUEST_EXISTS" -> "Người này đã gửi lời mời cho bạn. Hãy chấp nhận lời mời.";
                case "ALREADY_FRIENDS" -> "Hai bạn đã là bạn bè của nhau.";
                case "QUOTA_EXCEEDED" -> "Đã đạt giới hạn dung lượng lưu trữ.";
                case "FILE_TOO_LARGE" -> "Tệp vượt quá kích thước cho phép (tối đa 25MB cho tệp chat, 5MB cho ảnh).";
                case "HASH_MISMATCH" -> "Kiểm tra toàn vẹn tệp thất bại. Vui lòng thử tải lại.";
                case "SERVER_BUSY" -> "Máy chủ đang bận xử lý. Vui lòng thử lại sau giây lát.";
                default -> Objects.toString(e.getMessage(), "Không thể thực hiện thao tác.");
            };
        }
        return Objects.toString(e.getMessage(), "Không thể kết nối tới máy chủ. Vui lòng kiểm tra mạng.");
    }
}
