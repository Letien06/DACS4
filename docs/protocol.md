# Giao thức SafeChat

Đặc tả chi tiết nằm trong [giao thức v2](05-protocol-v2.md).

Client mở kết nối TCP, gửi `HELLO` với danh sách phiên bản hỗ trợ rồi dùng `AUTH_LOGIN` hoặc `AUTH_REGISTER`. Server xác định người gửi từ phiên đã xác thực.

Mỗi khung gồm bốn byte độ dài theo thứ tự big-endian và phần thân JSON UTF-8, tối đa 1 MiB. `WireMessage` phân biệt `REQUEST`, `RESPONSE` và `EVENT`. Phản hồi giữ `requestId` của yêu cầu. Sự kiện được server chủ động gửi đến phiên phù hợp.

Các lớp dùng chung nằm ở [common/social](../common/src/main/java/com/p2p/common/social/). Dữ liệu tin nhắn và tệp đi qua TCP. UDP phục vụ tìm máy chủ trong LAN ở tầng mạng và chỉ báo đang nhập.
