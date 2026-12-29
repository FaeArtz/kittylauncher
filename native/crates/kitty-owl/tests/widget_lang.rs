//! Die übersetzten eingebauten Widgets (assets/lang/widgets-de.tsv) müssen weiter laden.

use kitty_owl::program::Program;
use std::{collections::BTreeMap, fs, path::Path};

#[test]
fn translated_widgets_still_load() {
    let assets = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../app/src/main/assets");
    let table = fs::read_to_string(assets.join("lang/widgets-de.tsv")).unwrap();
    let mut files: BTreeMap<&str, String> = BTreeMap::new();
    for line in table.lines().filter(|l| !l.is_empty() && !l.starts_with('#')) {
        let [file, from, to] = line.split('\t').collect::<Vec<_>>()[..] else {
            panic!("three columns: {line}")
        };
        let src = files
            .entry(file)
            .or_insert_with(|| fs::read_to_string(assets.join(format!("widgets/{file}.owl"))).unwrap());
        assert_eq!(src.matches(from).count(), 1, "{file}: {from}");
        *src = src.replace(from, to);
    }
    for (file, src) in files {
        Program::load(&src).unwrap_or_else(|e| panic!("{file}: {}", e.format(&src)));
    }
}
