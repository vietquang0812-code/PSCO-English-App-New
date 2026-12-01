HƯỚNG DẪN TẠO FILE .APK BẰNG GITHUB ACTIONS (KHÔNG CẦN CÀI ANDROID STUDIO)
==========================================================================
1. Giải nén file PscoCaseStudyBuddyAndroid.zip trên máy tính hoặc điện thoại.
   (Lưu ý: bên trong đã có sẵn thư mục ẩn .github/workflows/build-apk.yml)
2. Vào https://github.com -> đăng nhập (hoặc tạo tài khoản miễn phí).
3. Bấm dấu "+" góc trên bên phải -> chọn "New repository" -> đặt tên bất kỳ (ví dụ: psco-app) -> bấm "Create repository".
4. Bấm vào dòng "uploading an existing file" -> kéo thả toàn bộ các file/thư mục bên trong PscoCaseStudyBuddyAndroid (bao gồm cả thư mục .github) vào -> bấm "Commit changes".
   * Mẹo: Trên Windows/Mac, nhớ bật hiện file ẩn (Show Hidden Files) nếu kéo thả để chắc chắn có thư mục ".github".
5. Chuyển sang tab "Actions" ở trên cùng của repo -> chờ khoảng 2 phút cho vòng tròn chuyển thành dấu tích xanh (✓).
6. Bấm vào lần chạy vừa xong -> cuộn xuống phần "Artifacts" -> bấm tải "PSCO-Case-Study-Buddy-APK" về -> giải nén lấy file app-debug.apk gửi sang điện thoại Android cài đặt!
