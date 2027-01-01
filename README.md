**(Full Create by AI)**

# MT_Region

Mod **test / thử nghiệm** cho **Minecraft 1.21.1 (NeoForge 21.1.268)**.

> **Cảnh báo:** Đây là mod thử nghiệm để test đa luồng theo region. **Cân nhắc kỹ trước khi sử dụng — không đảm bảo tính ổn định hay tương thích với mod khác.** Có thể xảy ra lỗi logic, lệch thứ tự tick vanilla, crash hoặc hỏng world. Luôn backup world trước khi chạy.

## Lưu ý kỹ thuật
- `MAX_NEAR_CHUNKS = 1` mặc định để ép stress-test biên (mỗi chunk là 1 region riêng), không phải cấu hình tối ưu chơi thật.
- Mod ngoài mặc định bị auto-blacklist về Main (`ModAcl`); chỉ `minecraft` chạy trên worker trừ khi tự khai qua `-Dmt_region.parallelMods=...`.
- Tương tác qua biên chunk có thể trễ vài tick — redstone zero-tick, BUD, quasi-connectivity và các farm nhạy thứ tự update có thể lệch hoặc hỏng.
- Không lưu trạng thái region qua save/load; restart server sẽ liên kết lại chunk từ đầu.
- Chưa test tải nặng / server đông người / modpack lớn; nhánh `exp/tick-overhaul` mới pass unit test chứ chưa burn-in in-game lâu dài.
- Cờ tắt nhanh khi gặp lỗi: `-Dmt_region.singleThread=true` (ép chạy tuần tự trên Main) hoặc `-Dmt_region.sharedScheduler=false` (tách lại worker pool theo dimension).

## Build & Test
```powershell
.\gradlew.bat compileJava compileTestJava
.\gradlew.bat runFeatureTests "-Dmt_region.maxNearChunks=32"
```

## License
Unlicense
