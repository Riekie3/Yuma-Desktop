// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Proof for the Rust rebuild (docs/desktop/PLAN-RUST-REBUILD.md): a window drawn by the
//! graphics chip, the existing Kotlin logic and the music player in one process.
//! Usage: <Java folder> <file with the class path> <data folder> <folder of libmpv-2.dll>
mod gpu;
mod jvm;

use std::sync::mpsc::Receiver;
use std::time::{Duration, Instant};
use windows::Win32::System::ProcessStatus::{
    GetProcessMemoryInfo, PROCESS_MEMORY_COUNTERS, PROCESS_MEMORY_COUNTERS_EX2,
};
use windows::Win32::System::Threading::GetCurrentProcess;

/// The figure used in docs/desktop/PERFORMANCE.md: memory that only this program uses.
fn memory(label: &str) {
    let mut counters = PROCESS_MEMORY_COUNTERS_EX2::default();
    counters.cb = size_of_val(&counters) as u32;
    // SAFETY: the struct starts with the older one and `cb` gives its real size.
    let read = unsafe {
        let pointer: *mut PROCESS_MEMORY_COUNTERS = (&raw mut counters).cast();
        GetProcessMemoryInfo(GetCurrentProcess(), pointer, counters.cb)
    };
    if read.is_ok() {
        println!("  {label:<34}{:6.1} MB", counters.PrivateWorkingSetSize as f64 / 1048576.0);
    }
}

struct Checks {
    failed: u32,
    events: Receiver<Vec<u8>>,
}

impl Checks {
    fn expect(&mut self, start: &str) {
        let answer = match self.events.recv_timeout(Duration::from_secs(40)) {
            Ok(bytes) => String::from_utf8(bytes).unwrap_or_else(|_| "not UTF-8".into()),
            Err(_) => "no answer".into(),
        };
        let ok = answer.starts_with(start);
        self.failed += u32::from(!ok);
        println!("{} {answer}", if ok { "ok  " } else { "FAIL" });
    }
}

fn main() -> windows::core::Result<()> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [runtime, class_path, data, libmpv] = args.as_slice() else {
        panic!("4 arguments needed, see run.ps1");
    };
    let window = gpu::Page::new()?;
    window.draw(300)?;
    memory("window, 60 covers, glass");

    let class_path = std::fs::read_to_string(class_path).expect("class path file");
    let mut options = vec![format!("-Djava.class.path={}", class_path.trim())];
    options.push(format!("-Dyuma.libmpvDir={libmpv}"));
    // Measured 2026-12-25: 91 MB instead of 112 MB with the options of version 1.5.0.
    options.extend(
        "-Xmx160m -Xms16m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k -XX:MinHeapFreeRatio=10 \
         -XX:MaxHeapFreeRatio=20 -XX:ReservedCodeCacheSize=48m -Xrs"
            .split_whitespace()
            .map(String::from),
    );
    let begin = Instant::now();
    let (brain, events) = jvm::Brain::load(runtime, &options)?;
    let mut checks = Checks { failed: 0, events };
    brain.start(data);
    checks.expect("ready");
    println!("     the logic is ready after {} ms", begin.elapsed().as_millis());

    let mut times = Vec::new();
    for _ in 0..1000 {
        let sent = Instant::now();
        brain.call("echo");
        let _ = checks.events.recv();
        times.push(sent.elapsed());
    }
    times.sort();
    println!("     there and back: {:?} (middle), {:?} (slowest 1 %)", times[500], times[990]);

    brain.call("echo Ünï 日本 🎵 العربية");
    checks.expect("echo Ünï 日本 🎵 العربية");
    brain.call("nonsense");
    checks.expect("failed IllegalStateException");
    brain.call("secret");
    checks.expect("secret ok ✓");
    brain.call("database");
    checks.expect("database MusicDatabase");
    memory("+ Kotlin logic");
    brain.call("play Kevin MacLeod");
    checks.expect("play started");
    std::thread::sleep(Duration::from_secs(8));
    brain.call("where");
    checks.expect("where PLAYING");
    window.draw(60)?;
    memory("+ a song playing");
    println!("RESULT failed={}", checks.failed);
    // Java's own threads are still running; a normal return would wait for them.
    std::process::exit(i32::from(checks.failed != 0));
}
