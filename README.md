# SafeChat

Đồ án Cơ sở 4 của Lê Cao Sơn Tiến (24IT270, 24SE3).

Ứng dụng chat desktop Java 17 theo mô hình Client–Server với giao diện dựa trên R-Connect. TCP xử lý tài khoản, tin nhắn, lịch sử, tệp và tín hiệu thiết lập cuộc gọi. UDP hỗ trợ trạng thái đang nhập, dò máy chủ LAN ở tầng giao thức và truyền âm thanh, video trực tiếp giữa hai client. Server gọi OpenAI Moderation để cảnh báo ảnh đính kèm có dấu hiệu bạo lực và giữ khóa API tại server.

## Chạy nhanh trên Windows

1. Cài MySQL Server (đã kiểm tra trên 9.6 cho Windows) và Java 17 hoặc JBR 17 của IntelliJ. `java` và `keytool` phải có trên PATH.
2. Chạy `CHAT_DEMO.cmd` ở thư mục DACS4, hoặc `scripts/start-demo.ps1` trong thư mục sản phẩm.
3. Tài khoản giả lập `demo_alice`, `demo_bob`, `demo_carol`; mật khẩu **SafeChat-Demo-2026** chỉ dành cho demo local.
4. Đăng nhập hai cửa sổ bằng alice/bob, vào Trò chuyện, gửi tin nhắn hoặc chọn nhóm học tập.
5. Dừng server demo bằng `scripts/stop-demo.ps1`. Tắt các client bằng nút đóng cửa sổ.

Script dùng các JAR đã đóng gói; không cần Maven để chạy. Cổng mặc định TCP 5000, UDP 5001/5002. MySQL chạy ở 127.0.0.1:3316, tệp đính kèm nằm trong `data/media`, log demo trong `data/demo-logs`. Không chạy hai server trên cùng database. Không gửi thư mục `config` hoặc `data` lên Git.

## MySQL và Workbench

SafeChat dùng lược đồ MySQL phiên bản 2 với 17 bảng nghiệp vụ và bảng `schema_migrations`. Máy mới được khởi tạo khi chạy server. Nếu nâng cấp bản MySQL v1, dừng server và chạy từ thư mục dự án bằng PowerShell. Dùng một thư mục sao lưu mới cho mỗi lần nâng cấp.

```powershell
.\scripts\backup-data.ps1 -Destination ..\backups\safechat-before-v2
.\scripts\upgrade-mysql-v2.ps1 -Backup ..\backups\safechat-before-v2
```

Script kiểm tra bản sao lưu, phiên bản và các bảng sắp bỏ. Nếu còn dữ liệu ở các bảng này, script dừng trước khi thay đổi. Sau khi nâng cấp, dùng JAR đã biên dịch từ cùng phiên bản mã nguồn. Không chạy lại JAR cũ trên cơ sở dữ liệu v2.


Máy chủ SafeChat lưu dữ liệu bằng MySQL InnoDB, dùng Connector/J qua JDBC. Máy khách vẫn kết nối với SafeChat qua TCP/UDP. Chỉ máy chạy server cần MySQL Server. MySQL Workbench dùng để quản trị và xem dữ liệu.

- Lần đầu, chạy `.\scripts\start-mysql.ps1` từ thư mục sản phẩm. Script tìm bộ cài ở Program Files\MySQL hoặc dùng đường dẫn thư mục bin trong biến `SAFECHAT_MYSQL_BIN`. Script khởi tạo máy chủ riêng ở địa chỉ loopback, không thay đổi dịch vụ MySQL sẵn có. Sau khi khởi động lại máy, mở demo hoặc chạy lại script trước khi dùng Workbench.
- Trong Workbench, chọn kết nối **SafeChat**. Trên máy mới, tạo kết nối Standard TCP/IP tới `127.0.0.1`, cổng `3316`, user `safechat_user`, schema `safechat`. Dùng mật khẩu tại dòng `password=` của `data/mysql-local/client.local`. Không gửi tệp này, tệp admin hay thư mục dữ liệu cho người khác. Mở `scripts/mysql-check.sql` để đếm tin nhắn theo hội thoại. Workbench 8 có thể báo không hỗ trợ đầy đủ phiên bản máy chủ 9.6.
- Các bảng được tạo từ [schema.sql](server/src/main/resources/mysql/schema.sql) khi SafeChat mở cơ sở dữ liệu lần đầu. Demo chỉ tạo bộ tài khoản mẫu khi bảng người dùng trống. Không đổi tên hay di chuyển thư mục đã tạo MySQL vì server.ini chứa đường dẫn tuyệt đối.
- Để nhập một lần từ bản SQLite cũ, dừng server Java, chạy script khởi động MySQL và dùng lệnh sau **trước khi chạy demo**, với schema chưa có dữ liệu và thư mục `data/media` tương ứng. Lệnh từ chối đích đã có bản ghi. Máy đã chuyển dữ liệu thành công không cần chạy lại.

```powershell
java -cp server/target/server-1.0.0-SNAPSHOT-shaded.jar com.p2p.server.ops.MigrateToMySql server/config/social.properties data/social-network.db
```

### Sao lưu và phục hồi

Dừng Java server, giữ MySQL hoạt động. Chọn các thư mục mới ngoài thư mục dữ liệu. Bản sao bao gồm SQL, media và danh sách mã SHA-256. Chỉ phục hồi bản sao tin cậy. Không đưa bản sao vào Git hay gói phát hành.

```powershell
.\scripts\backup-data.ps1 -Destination ..\backups\safechat-snapshot
.\scripts\restore-data.ps1 -Backup ..\backups\safechat-snapshot -NewDataRoot ..\backups\restored
```

Phục hồi tạo schema riêng `safechat_restore_*`, ghi tên vào `schema.txt` cạnh thư mục media. Để thử bản phục hồi, tạo bản riêng của client.local trong thư mục được bảo vệ, thay giá trị database bằng tên schema mới. Dùng bản sao social.properties cùng thư mục cấu hình, trỏ database.mysql.client tới tệp riêng, storage.root tới thư mục media phục hồi và database.path tới tệp khóa logic trong thư mục phục hồi. Chạy JAR server với bản cấu hình đó khi server chính đã dừng.

Nếu phải quay lại SQLite, dừng server rồi khôi phục mã, tệp .db và media cùng thời điểm từ bản sao trước chuyển đổi vào thư mục riêng. Không tự động gộp nội dung mới phát sinh trên MySQL vào SQLite.

## Gọi thoại và video trên LAN

1. Đăng nhập hai tài khoản đã kết bạn trên các máy cùng mạng và để cả hai trực tuyến.
2. Mở cuộc trò chuyện riêng, chọn biểu tượng điện thoại hoặc camera. Ở client còn lại, chọn **Trả lời**.
3. Cho phép Java truy cập micrô/camera và nhận lưu lượng UDP trên mạng riêng khi hệ điều hành yêu cầu. Khi gọi video, mỗi client cần camera để gửi hình từ thiết bị đó.

Server chuyển tín hiệu mời, trả lời và kết thúc qua TCP. Mỗi client mở cổng UDP động cho âm thanh và video và gửi dữ liệu trực tiếp tới client kia. Hai máy cần truy cập được các cổng UDP của nhau. Mạng có NAT hoặc chặn kết nối trực tiếp có thể ngăn cuộc gọi truyền âm thanh hoặc hình ảnh. Phần AI kiểm tra ảnh đính kèm trong chat.

## Cấu hình AI trên server

Chạy `scripts/start-demo.ps1 -ConfigureAi` để nhập khóa API kín trong terminal. Khóa chỉ tồn tại trong môi trường tiến trình server của lần chạy đó. Có thể dùng biến môi trường `OPENAI_API_KEY` do người vận hành cấu hình trước khi chạy `scripts/run-server.ps1`; không đặt khóa trong source, properties, báo cáo hoặc chat với trợ lý.

Ảnh PNG/JPEG tối đa 5 MiB và 20 megapixel được gửi từ server tới `https://api.openai.com/v1/moderations` qua HTTPS. Client có thông báo về việc gửi ảnh tới dịch vụ AI. Mô hình `omni-moderation-latest` là mô hình có sẵn, không phải mô hình tự huấn luyện.

| Kết quả | Hành vi |
|---|---|
| CHECKING | Đang kiểm tra, chưa gửi |
| CLEAR | Chưa vượt ngưỡng, có thể gửi; AI có thể nhầm |
| WARNING | Người gửi xác nhận, người nhận xác nhận trước xem/tải |
| BLOCKED | Không được gửi hoặc tải |
| UNAVAILABLE | Thiếu khóa/lỗi/timeout; chưa gửi, có thể thử lại |

Chưa có khóa API thì chat văn bản và tệp thông thường vẫn hoạt động; ảnh báo UNAVAILABLE. Không có bộ nhận diện bằng tên ảnh hoặc màu sắc giả làm AI. Kết quả kiểm thử tự động dùng fixture chỉ xác minh logic tích hợp và chính sách, không chứng minh độ chính xác mô hình.

## Tìm chức năng trong mã máy chủ

Mở `server/src/main/java/com/p2p/server/`. Điểm vào của JAR là `ServerMain.main()`. Cấu hình được đọc bởi `config/ServerConfig`. Cửa sổ giám sát nằm ở `ui/ServerMonitor`.

| Công việc | Lớp và phương thức |
|---|---|
| Mở cổng, quản lý phiên TCP, UDP và điều phối sự kiện | `network/SocialServer`, `UdpService`, `EventDispatcher` |
| Đọc và ghi khung TCP, quản lý hàng đợi gửi | `network/ClientConnection.read()`, `send()`, `write()` |
| Kiểm tra phiên và chọn bộ xử lý lệnh | `controller/RequestRouter.handle()`, `dispatch()` |
| Đăng ký và đăng nhập | `controller/AuthController` → `service/AuthService` → `repository/UserRepository` |
| Gửi lời mời kết bạn | `controller/FriendController` → `service/SocialService` → `FriendService.sendFriendRequest()` → `repository/FriendRepository.createPending()` |
| Nhắn tin và quản lý nhóm | `controller/MessageController`, `GroupController` → `service/SocialService` → `MessageService`, `GroupService` → `repository/MessageRepository`, `GroupRepository` |
| Lưu thông báo | `service/ServiceContext.notifyUser()` → `repository/NotificationRepository.upsert()` |
| Gửi tệp và kiểm tra ảnh | `controller/MediaController`, `network/DownloadPump`, `service/MediaService`, `ImageModerationService`, `ai/ImageModerator` |
| Chuyển tín hiệu cuộc gọi, giới hạn tần suất | `network/CallSignalHandler`, `RateLimiter` |

Với `MESSAGE_SEND`, `RequestRouter` lấy ID người gửi từ phiên đã xác thực. `MessageController` kiểm tra giới hạn gửi. `SocialService.execute()` kiểm tra khóa chống lặp rồi gọi `dispatch()` để chuyển lệnh đến `MessageService`. Các repository dùng chung kết nối JDBC do `database/SocialDatabase` cấp cho giao dịch. Số thứ tự trong phòng, nội dung, thông báo, sự kiện và kết quả chống lặp được lưu hoặc hoàn tác cùng nhau. Sau khi giao dịch thành công, máy gửi nhận phản hồi `STORED` và `EventDispatcher` phát sự kiện `MESSAGE_CREATED` cho các thành viên trực tuyến.

Các công cụ sao lưu, chuyển dữ liệu và tạo dữ liệu minh họa nằm trong `ops/`.

Máy khách mở hồ sơ qua `PROFILE_GET`. Khi báo cáo vi phạm, `REPORT_CREATE` chỉ nhận `targetType=USER`. Quản trị viên tiếp nhận, xem xét và chọn `SUSPEND_USER` hoặc `NO_ACTION`. Dữ liệu ảnh đại diện và tệp chat dùng hai mục đích riêng `AVATAR` và `CHAT_FILE`.

## Build và kiểm thử

Chạy `scripts/test-mysql.ps1 -Offline` để build, kiểm thử với các schema MySQL tạm và chạy hai bài thử trên JAR. Dùng `scripts/build-all.ps1 -Offline` cho bộ kiểm thử tương thích có SQLite khi có `.m2-local`, hoặc bỏ `-Offline` khi cần tải phụ thuộc. Dùng Maven 3.9 và Java 17. Script chạy toàn bộ kiểm thử trước khi tạo shaded JAR. Báo cáo JUnit trong `common/target/surefire-reports`, `server/target/surefire-reports`, `client/target/surefire-reports`.

Các lớp mới gồm OpenAiImageModeratorTest, ImageModerationPolicyTest và SafeChatRuntimeTest. Chúng kiểm tra hợp đồng API, lỗi/timeout, ảnh đổi MIME, quyền xác nhận và chính sách qua TCP thật. LoadRuntimeTest đo workload nền với AI tắt để tách chi phí chat/file khỏi độ trễ dịch vụ ngoài. Không diễn giải số đo này thành hiệu năng AI.

## Demo LAN

Nhập địa chỉ IP và cổng TCP của server trên màn hình đăng nhập. Mở TCP 5000 và UDP 5001/5002 trên máy chủ theo cấu hình mạng thực tế. Để gọi thoại/video, cho phép thêm kết nối UDP trực tiếp giữa hai client. Chưa nghiệm thu LAN nhiều máy trong phiên phát triển này.

## Tài liệu và nguồn kế thừa

Kế hoạch/workflow ở thư mục DACS4; đề cương và báo cáo ở `output/docx`. Source nền lấy từ `D:\AVKU\Lập trình mạng\chat_message`, được sao chép và phát triển trong `chat-java`; phần chat/TCP/UDP/SQLite kế thừa được ghi riêng trong báo cáo. SafeChat dùng Client–Server cho nhắn tin và P2P cho luồng âm thanh/video trong cuộc gọi.

Mã và tài liệu ghi đúng giới hạn hiện tại: cần cấu hình khóa và bộ ảnh có nhãn để đánh giá AI thật; không có số liệu Accuracy/Precision/Recall/F1 đã xác minh.
