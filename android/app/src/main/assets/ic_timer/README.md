# ic_timer 资源

来自 ic-timer-lpe（https://github.com/kzktor/ic-timer-lpe）：

- `ic-timer`：CVE-2026-98260（POSIX CPU timer UAF）6.1.145 链的 arm64 静态可执行文件。
  已去掉调试符号/节区表以减小体积；`syms` 子命令用于从 boot.img 解析内核符号表，
  `ksu` 子命令用于完整提权链。
- `ksu_handoff.sh`：取得 uid=0 后的 KernelSU 家族管理器交接脚本。

仅支持 6.1.145-android14 内核。App 的「解析偏移」在设备上运行
`ic-timer syms <boot.img> /data/local/tmp/naiwa/ic-syms.txt`，把生成的符号表
保存为偏移规则；点击提权圆环时以 `IC_SYMS_FILE` 传入该规则并运行
`ic-timer ksu`。
