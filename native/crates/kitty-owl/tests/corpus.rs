//! Parst eine Sammlung echter .owl-Dateien (z. B. die von Omalauncher), Pfad in KITTY_OWL_CORPUS.
//! `KITTY_OWL_CORPUS=/pfad/widgets cargo test -p kitty-owl --test corpus -- --ignored`

use std::path::Path;

fn walk(dir: &Path, out: &mut Vec<std::path::PathBuf>) {
    for e in std::fs::read_dir(dir).unwrap().flatten() {
        let p = e.path();
        if p.is_dir() {
            walk(&p, out);
        } else if p.extension().is_some_and(|x| x == "owl") {
            out.push(p);
        }
    }
}

#[test]
#[ignore = "braucht KITTY_OWL_CORPUS"]
fn alle_dateien_parsen() {
    let dir = std::env::var("KITTY_OWL_CORPUS").expect("KITTY_OWL_CORPUS setzen");
    let mut files = Vec::new();
    walk(Path::new(&dir), &mut files);
    files.sort();
    assert!(!files.is_empty(), "keine .owl-Dateien in {dir}");
    let mut failed = Vec::new();
    for f in &files {
        let src = std::fs::read_to_string(f).unwrap();
        if let Err(e) = kitty_owl::parse(&src) {
            failed.push(format!("{}: {}", f.display(), e.format(&src)));
        }
    }
    println!("{} von {} geparst", files.len() - failed.len(), files.len());
    assert!(failed.is_empty(), "{}", failed.join("\n"));
}

/** Knoten-Arten aus upstream Schema.kt (KINDS) plus Canvas-Zeichenbefehle, die als Knoten geschrieben werden. */
const KINDS: &[&str] = &[
    "Column",
    "Row",
    "Flow",
    "Box",
    "Grid",
    "Text",
    "Image",
    "Button",
    "Progress",
    "Ring",
    "Sparkline",
    "Canvas",
    "Shader",
    "Spacer",
    "Terminal",
    "Browser",
    "Slider",
    "Input",
    "Popup",
    // Zeichenbefehle in Canvas (Schema.kt DRAW) und der Vollbild-Block eines Widgets
    "rect",
    "circle",
    "arc",
    "line",
    "path",
    "text",
    "image",
    "translate",
    "rotate",
    "scale",
    "clip",
    "layer",
    "sprite",
    "scene",
    "model",
    "screen",
];

fn nodes(b: &kitty_owl::ast::Body, out: &mut Vec<(String, bool)>) {
    use kitty_owl::ast::Item;
    for it in &b.items {
        match it {
            Item::Node { ty, body, .. } => {
                out.push((ty.clone(), false));
                nodes(body, out);
            }
            Item::Call { call, body, .. } => {
                out.push((call.name.clone(), true));
                if let Some(b) = body {
                    nodes(b, out);
                }
            }
            Item::If { then, or_else, .. } => {
                nodes(then, out);
                if let Some(e) = or_else {
                    nodes(e, out);
                }
            }
            Item::For { body, .. } => nodes(body, out),
            Item::Let { .. } => {}
        }
    }
}

#[test]
#[ignore = "braucht KITTY_OWL_CORPUS"]
fn knoten_sind_bekannt() {
    use kitty_owl::ast::Decl;
    let dir = std::env::var("KITTY_OWL_CORPUS").expect("KITTY_OWL_CORPUS setzen");
    let mut files = Vec::new();
    walk(Path::new(&dir), &mut files);
    let (mut total, mut unknown) = (0, std::collections::BTreeMap::<String, usize>::new());
    for f in &files {
        let w = kitty_owl::parse(&std::fs::read_to_string(f).unwrap()).unwrap();
        let mut comps: Vec<String> = Vec::new();
        let mut all = Vec::new();
        nodes(&w.body, &mut all);
        for d in &w.body.decls {
            if let Decl::Component { name, body, .. } = d {
                comps.push(name.clone());
                nodes(body, &mut all);
            }
        }
        for (ty, _call) in all {
            total += 1;
            if !KINDS.contains(&ty.as_str()) && !comps.contains(&ty) {
                *unknown.entry(ty).or_default() += 1;
            }
        }
    }
    println!("{total} Knoten, unbekannt: {unknown:?}");
    assert!(total > 0);
    assert!(unknown.is_empty(), "falsch gelesene Knoten: {unknown:?}");
}
