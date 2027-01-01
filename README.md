**(Full Create by AI)**

# MT_Region

Mod **test / thử nghiệm** cho **Minecraft 1.21.1 (NeoForge 21.1.268)**.

> **Cảnh báo:** Đây là mod thử nghiệm để test đa luồng theo region. **Cân nhắc kỹ trước khi sử dụng — không đảm bảo tính ổn định hay tương thích với mod khác.** Có thể xảy ra lỗi logic, lệch thứ tự tick vanilla, crash hoặc hỏng world. Luôn backup world trước khi chạy.

## Build & Test
```powershell
.\gradlew.bat compileJava compileTestJava
.\gradlew.bat runFeatureTests "-Dmt_region.maxNearChunks=32"
```

## License
Unlicense
