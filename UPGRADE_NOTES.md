# Shipper Pro – nâng cấp

## Thay đổi chính
- Chuẩn hóa ý nghĩa dữ liệu cũ: `address` là tên quán; `notes` là địa chỉ giao khách, ghi chú và SĐT. Không chuyển đổi ngược dữ liệu cũ.
- Thêm nhóm đơn nhiều khách cùng quán; mỗi khách lưu tiền hàng, tiền ship, địa chỉ/ghi chú, trạng thái thu và nợ riêng. Đơn cùng tên quán trong vòng 5 phút được tự động gộp; có thể gộp đơn cũ khi chỉnh sửa.
- Thêm tiền tip trong popup chi tiết; tip được tính vào tiền ship và tổng thu.
- Thêm phương thức thanh toán tiền mặt/chuyển khoản.
- Thêm sổ khách theo SĐT hoặc địa chỉ, nhãn VIP / Hay hẹn giờ / Khó tính / Bom hàng / Nợ dai và cảnh báo nợ nhiều lần.
- Thêm backup/restore JSON bao gồm đơn, nhóm khách, ảnh hóa đơn, hồ sơ khách, tài khoản ngân hàng và giao diện; nhắc sao lưu hàng tuần; yêu cầu gõ `XOA` khi xóa toàn bộ.
- Tách ảnh hóa đơn sang object store riêng, chuyển ảnh cũ sang kho ảnh khi khởi động và chỉ tải ảnh khi mở chi tiết/chỉnh sửa.
- Bổ sung Capacitor Filesystem và Share cho xuất CSV trên APK; JSON backup cũng hỗ trợ chia sẻ từ APK.
- Bổ sung thông tin chuyển khoản VietQR (SĐT/địa chỉ giao) và chia sẻ ảnh QR.
- Sửa nhận diện SĐT có dấu chấm/khoảng trắng; OCR dùng tiếng Việt + tiếng Anh.
- Sửa Enter trong ghi chú, màu chữ Light Mode, cập nhật thống kê sau xóa, thống kê thanh dưới theo tab hiện tại.
- Thoát HTML dữ liệu hiển thị, thay `eval()` bằng bộ tính toán an toàn.
- Chọn `www/` làm nguồn giao diện chính; workflow tự đồng bộ `index.html` và `sw.js` ở thư mục gốc.

## Kiểm tra đã thực hiện
- Kiểm tra cú pháp JavaScript bằng `node --check` cho các script trong HTML.
- Kiểm tra ID HTML không trùng.
- Kiểm tra file gốc và `www/` đã đồng bộ.
- Kiểm tra parser số điện thoại có dấu chấm và phép tính cơ bản.

## Giới hạn kiểm thử
- Chưa chạy được `npm install` trong môi trường đóng gói do lệnh cài phụ thuộc bị timeout; cần chạy GitHub Actions để xác nhận build APK và kiểm tra xuất/chia sẻ file trên thiết bị Android thật.
- Không triển khai chế độ offline hoàn toàn theo yêu cầu; app vẫn giữ cơ chế hiện tại và dùng mạng cho VietQR/OCR CDN.
- CSV dùng cho dữ liệu dạng bảng; để sao lưu đầy đủ ảnh hóa đơn, ngân hàng và hồ sơ khách, hãy dùng Backup JSON.

## Bổ sung theo yêu cầu 08/12/2026

- Đơn nhóm hiển thị ghi chú/địa chỉ giao riêng ngay trong thẻ từng khách ở popup chi tiết; không còn gom ghi chú khách con vào một khối chung.
- Popup chi tiết đơn nhóm có checkbox thu tiền riêng từng khách, phương thức tiền mặt/chuyển khoản riêng và nút trả nợ quán riêng từng khách.
- Ở tab Lịch sử, đơn đang nợ quán hiển thị nút `NỢ` tại cột Thu; bấm xác nhận sẽ xóa trạng thái nợ quán của toàn bộ nhóm. Có hoàn tác qua thông báo.
- Đơn đơn lẻ đang nợ quán có nút trả nợ ngay trong popup chi tiết.
- Form tạo đơn thêm trạng thái đã thu, nợ quán và phương thức thanh toán riêng cho từng khách bổ sung; khi sửa đơn nhóm, các trạng thái này được nạp lại để chỉnh sửa.
- Backup/Restore dùng JSON cho dữ liệu đầy đủ; CSV vẫn được giữ riêng cho trao đổi bảng đơn hàng, không dùng làm bản sao lưu.

- Form tạo đơn: khối "Lấy thêm khách cùng quán" chuyển xuống dưới cùng (sau địa chỉ/SĐT/hồ sơ khách của Khách 1, ngay trên nút Lưu Đơn).
- Ô Hàng/Ship của khách thêm dùng chung bàn phím số của app (không còn bàn phím điện thoại); bấm OK tự nhảy Hàng → Ship → địa chỉ.
- Chi tiết đơn gom: ẩn nút Gọi/SMS/Zalo/QR/Nhắc nợ; chạm vào từng khách mới hiện, dùng đúng SĐT và số tiền của khách đó.
- Bỏ hẳn khối 'Hồ sơ khách quen' khỏi form tạo đơn (Sổ khách trong cài đặt vẫn giữ). Lịch sử dùng chung popup chi tiết nên cũng áp dụng chạm-vào-khách.

## Tự tick đã thu từ thông báo ngân hàng (11/12/2026)

- **Mã khách & VietQR (`code`)**: Mỗi khách/đơn có mã ngắn `SP1..SP9999` (bỏ qua mã của khách chưa thu, tái sử dụng sau khi đã thu xong). Nội dung chuyển khoản VietQR (`addInfo`) đổi thành `<mã> <SĐT chỉ gồm chữ số>` (giới hạn 50 ký tự) và hiển thị mã trong popup chi tiết.
- **Native Android (`native/banknotify/` + `scripts/inject-native.js`)**: Bổ sung plugin Capacitor nội bộ `BankNotify` và `NotificationListenerService` chạy nền (lưu hàng đợi SharedPreferences tối đa 200 sự kiện / 48 giờ, chống trùng 120 giây, không xin `QUERY_ALL_PACKAGES` hay quyền SMS). Workflow `.github/workflows/build.yml` tự chèn plugin vào `android/` mỗi lần build và kiểm tra idempotency.
- **Parser & Tự đối chiếu (`www/index.html`)**: Hỗ trợ mẫu thông báo MB Bank (chỉ lấy tiền vào `+`, giờ, nội dung ND; bỏ qua và không lưu số dư `SD`, người gửi `TU`, số TK) và bộ parser chung cho nhiều ngân hàng khác. Khớp theo thứ tự ưu tiên: Mã `SP` → SĐT → Số tiền (duy nhất trong 24h).
- **Giao diện & Hộp thư gợi ý**: Cài đặt bật/tắt (Tắt / Chỉ gợi ý / Tự tick), chọn app ngân hàng theo dõi & tin cậy, nút **Tiền vào chưa khớp**, tô màu xanh dương + biểu tượng `⚡` và bộ lọc **Chờ đối chiếu** cho các đơn tự tick chưa đối chiếu. Chỉ hoạt động trong APK Android; trên trình duyệt ẩn tính năng và hiện ghi chú.
- **Tiện ích khi thu tiền**: Tự đóng popup QR + rung + thông báo xanh khi nhận đúng tiền của khách đang mở QR; bổ sung `ND: <mã> <SĐT>` vào tin nhắn SMS và nút **Copy STK + Nội dung CK** trong chi tiết đơn và popup QR.
- **Backup/Restore**: Giữ `code` và `autoPaid` theo dữ liệu đơn; không đưa cấu hình `shipper_autopay*` vào file sao lưu.
