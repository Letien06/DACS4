# 01 — Mã nguồn và phạm vi của SafeChat

SafeChat phát triển từ ứng dụng Kết Nối (`chat_message`). Dự án kế thừa cách tổ chức Maven thành ba mô-đun, nền giao diện Swing và cách đóng khung dữ liệu TCP. Xem [README](../README.md) để biết nguồn gốc và cách khởi chạy.

## Các mô-đun đang chạy

| Mô-đun | Điểm bắt đầu | Trách nhiệm |
|---|---|---|
| client | `ClientMain.main()` → `SocialWindow` | Dựng giao diện, gửi yêu cầu và cập nhật trạng thái khi nhận phản hồi hoặc sự kiện. |
| common | `com.p2p.common.social` | `WireMessage` mô tả bản tin, `Json` cấu hình Jackson, `WireCodec` xử lý khung TCP và `UdpCodec` xử lý gói UDP. |
| server | `ServerMain.main()` → `network.SocialServer` | Xác thực, quản lý phiên, xử lý nghiệp vụ và truy cập MySQL qua JDBC. |

## Theo dõi một yêu cầu

Khi gửi lời mời kết bạn, `PeopleView` chuyển ID người nhận cho `FriendController` của client. `SocialClient` gửi lệnh `FRIEND_REQUEST` qua TCP. Tại server, `ClientConnection` đọc bản tin và `RequestRouter` kiểm tra phiên. `FriendController` của server áp dụng giới hạn gửi rồi gọi `SocialService.execute()`. `FriendService` kiểm tra quyền và quan hệ hiện có. `FriendRepository.createPending()` ghi lời mời mới. Server trả phản hồi cho người gửi và phát sự kiện đến các phiên liên quan.

Xem [giao thức](05-protocol-v2.md) và [kết quả kiểm thử](implementation-status.md).
