//! Entpackt ein Rootfs auf dem Host, zum Prüfen gegen das echte Arch-ARM-Image:
//! cargo run --release --example extract -- <tarball> <ziel>
fn main() {
    let args: Vec<String> = std::env::args().collect();
    let [_, tarball, dest] = args.as_slice() else {
        eprintln!("Aufruf: extract <tarball> <ziel>");
        std::process::exit(2);
    };
    let t = std::time::Instant::now();
    let n = kitty_core::rootfs::extract(tarball.as_ref(), dest.as_ref(), &mut |_, _| true).unwrap_or_else(|e| {
        eprintln!("Fehler: {e}");
        std::process::exit(1);
    });
    println!("{n} Einträge in {:.1?}", t.elapsed());
}
