use kitty_owl::eval::{Ev, Globals, Scope};
use kitty_owl::parser::parse_expr;
use kitty_owl::value::{Map, Value};

struct G;

impl Globals for G {
    fn name(&self, name: &str) -> Option<Value> {
        Some(match name {
            "cpu" => Value::Num(42.5),
            "label" => Value::str("CPU"),
            "nothing" => Value::Null,
            "apps" => kitty_owl::json::parse_or_text(
                r#"[{"name":"Firefox","score":2},{"name":"Files"},{"name":"Termux"},{"name":"Google Maps","alias":"karten"}]"#,
            ),
            "weather" => kitty_owl::json::parse_or_text(r#"{"temp": 21.4, "days": [{"max": 23}, {"max": 19}]}"#),
            _ => return None,
        })
    }
    fn theme(&self, name: &str) -> Option<u32> {
        (name == "accent").then_some(0xffb48cff)
    }
    fn lang(&self) -> String {
        "de".into()
    }
}

fn ev(src: &str) -> Value {
    let e = parse_expr(src).unwrap_or_else(|e| panic!("{src}: {e:?}"));
    Ev::new(&G)
        .eval(&e, &Scope::default())
        .unwrap_or_else(|e| panic!("{src}: {e}"))
}

fn txt(src: &str) -> String {
    ev(src).text()
}

fn fehler(src: &str) -> String {
    let e = parse_expr(src).unwrap();
    Ev::new(&G).eval(&e, &Scope::default()).unwrap_err().0
}

#[test]
fn rechnen_wie_upstream() {
    assert_eq!(txt("1 + 2 * 3"), "7");
    assert_eq!(txt("7 / 0"), "0");
    assert_eq!(txt("-7 % 3"), "2");
    assert_eq!(txt("\"5\" + 1"), "51");
    assert_eq!(txt("\"5\" * 2"), "10");
    assert_eq!(txt("\"5\" == 5"), "true");
    assert_eq!(txt("nothing + 1"), "…");
    assert_eq!(txt("nothing ?? 3"), "3");
    assert_eq!(txt("nothing < 3"), "false");
    assert_eq!(txt("0 || \"x\""), "x");
    assert_eq!(txt("cpu > 40 ? \"heiß\" : \"ok\""), "heiß");
    assert_eq!(txt("[1, 2] + [3]"), "[1, 2, 3]");
}

#[test]
fn pfade_und_text() {
    assert_eq!(txt("weather.temp"), "21.4");
    assert_eq!(txt("weather.days[1].max"), "19");
    assert_eq!(txt("weather.days[-1].max"), "19");
    assert_eq!(txt("weather.days.length"), "2");
    assert_eq!(txt("weather.missing.deeper"), "…");
    assert_eq!(txt("\"${label} ${round(cpu)}%\""), "CPU 43%");
    assert_eq!(txt("\"abc\"[-1]"), "c");
}

#[test]
fn zahlen_und_text_funktionen() {
    assert_eq!(txt("round(2.5)"), "3");
    assert_eq!(txt("round(-2.5)"), "-2");
    assert_eq!(txt("round(3.14159, 2)"), "3.14");
    assert_eq!(txt("round(nothing)"), "…");
    assert_eq!(txt("clamp(15, 0, 10)"), "10");
    assert_eq!(txt("min([3, 1, 2])"), "1");
    assert_eq!(txt("max(3, 9, 2)"), "9");
    assert_eq!(txt("fixed(2, 2)"), "2.00");
    assert_eq!(txt("pad(7, 3, \"0\")"), "007");
    assert_eq!(txt("pad(\"ab\", -4, \".\")"), "ab..");
    assert_eq!(txt("sub(\"kittylauncher\", 0, 5)"), "kitty");
    assert_eq!(txt("sub(\"kittylauncher\", -8)"), "launcher");
    assert_eq!(txt("upper(\"größe\")"), "GRÖSSE");
    assert_eq!(txt("capitalize(\"mia\")"), "Mia");
    assert_eq!(txt("split(\"a,b,,c\", \",\")"), "[a, b, , c]");
    assert_eq!(txt("join([1, \"x\", true], \"-\")"), "1-x-true");
    assert_eq!(txt("lines(\"a\\n\\n b \\n\")"), "[a,  b ]");
    assert_eq!(txt("words(\"  a  b c \")"), "[a, b, c]");
    assert_eq!(txt("sh(\"it's\")"), "'it'\\''s'");
    assert_eq!(txt("enc(\"a b&ü\")"), "a%20b%26%C3%BC");
    assert_eq!(txt("fmtBytes(1536)"), "1.5K");
    assert_eq!(txt("fmtBytes(512)"), "512B");
    assert_eq!(txt("fmtDuration(3725)"), "1h 2m");
    assert_eq!(txt("fmtNum(1234567.891)"), "1.234.568");
    assert_eq!(txt("fmtNum(1234.5, 1)"), "1.234,5");
    assert_eq!(txt("fmtNum(1534, {compact: true})"), "1,5k");
    assert_eq!(txt("fmtNum(2000000, {compact: true})"), "2M");
    assert_eq!(txt("fmtNum(5, {sign: true})"), "+5");
    assert_eq!(txt("int(\"42.9\")"), "42");
    assert_eq!(txt("num(\"x\", 0)"), "0");
    assert_eq!(txt("match(\"v1.2.3\", \"(\\\\d+)\\\\.(\\\\d+)\")"), "[1, 2]");
    assert_eq!(txt("matchAll(\"a1b22c\", \"\\\\d+\")"), "[1, 22]");
    assert_eq!(txt("toJson({a: [1, 2.5, \"x\"]})"), "{\"a\":[1,2.5,\"x\"]}");
    assert_eq!(txt("parseJson(\"[1,2]\")[1]"), "2");
    assert_eq!(txt("fromBase64(toBase64(\"miau\"))"), "miau");
}

#[test]
fn listen_und_lambdas() {
    assert_eq!(txt("map([1, 2, 3], x => x * 2)"), "[2, 4, 6]");
    assert_eq!(txt("[1, 2, 3].map(x => x * 2)"), "[2, 4, 6]");
    assert_eq!(txt("[5, 6].map((x, i) => i)"), "[0, 1]");
    assert_eq!(
        txt("filter(apps, a => startsWith(a.name, \"F\")).map(a => a.name)"),
        "[Firefox, Files]"
    );
    assert_eq!(txt("find(apps, a => a.name == \"Termux\").name"), "Termux");
    assert_eq!(txt("sum([1, 2, 3])"), "6");
    assert_eq!(txt("avg([])"), "…");
    assert_eq!(
        txt("sortBy(apps, a => a.name).map(a => a.name)"),
        "[Files, Firefox, Google Maps, Termux]"
    );
    assert_eq!(txt("sort([10, 9, 1])"), "[1, 9, 10]");
    assert_eq!(txt("reduce([1, 2, 3], (acc, x) => acc + x, 10)"), "16");
    assert_eq!(txt("scan([1, 2, 3], (acc, x) => acc + x, 0)"), "[1, 3, 6]");
    assert_eq!(txt("range(3)"), "[0, 1, 2]");
    assert_eq!(txt("range(10, 0, -4)"), "[10, 6, 2]");
    assert_eq!(txt("chunk(range(5), 2)"), "[[0, 1], [2, 3], [4]]");
    assert_eq!(txt("unique([1, 1, \"1\", 2])"), "[1, 1, 2]");
    assert_eq!(txt("flatten([[1, [2]], 3])"), "[1, [2], 3]");
    assert_eq!(txt("take(\"kitty\", 3)"), "kit");
    assert_eq!(txt("indexOf([4, 5], 5)"), "1");
    assert_eq!(txt("keys(weather)"), "[temp, days]");
    assert_eq!(txt("entries({a: 1})[0].key"), "a");
    assert_eq!(txt("set([1, 2, 3], -1, 9)"), "[1, 2, 9]");
    assert_eq!(txt("remove({a: 1, b: 2}, \"a\")"), "{b: 2}");
    assert_eq!(txt("merge({a: 1}, {a: 2, b: 3})"), "{a: 2, b: 3}");
    assert_eq!(
        txt("groupBy([1, 2, 3, 4], x => x % 2 == 0 ? \"g\" : \"u\")"),
        "{u: [1, 3], g: [2, 4]}"
    );
    assert_eq!(txt("get(weather, \"nope\", 7)"), "7");
    assert_eq!(txt("rank(apps, \"fi\").map(a => a.name)"), "[Firefox, Files]");
    assert_eq!(txt("rank(apps, \"karten\").map(a => a.name)"), "[Google Maps]");
    assert_eq!(txt("strongMatch(\"Termux\", \"term\")"), "true");
}

#[test]
fn zufall_mit_seed_ist_stabil() {
    // gleiche Werte wie upstream hash(): FNV-1a + murmur3-Mix
    let h = ev("hash(\"kitty\")").num().unwrap();
    assert!((0.0..1.0).contains(&h));
    assert_eq!(ev("hash(\"kitty\")"), ev("hash(\"kitty\")"));
    assert_ne!(ev("hash(\"kitty\")"), ev("hash(\"katze\")"));
    assert_eq!(txt("shuffle(range(6), 1)"), txt("shuffle(range(6), 1)"));
    assert_eq!(txt("sort(shuffle(range(6), 1))"), "[0, 1, 2, 3, 4, 5]");
}

#[test]
fn farben() {
    assert_eq!(ev("rgb(255, 0, 128)"), ev("\"#ff0080\"").clone().pipe_color());
    let Value::Color(c) = ev("alpha(accent, 0.5)") else {
        panic!()
    };
    assert_eq!(c.argb, 0x7fb48cff);
    assert_eq!(c.theme.as_deref(), Some("accent"));
    let Value::Color(m) = ev("mix(\"#000000\", \"#ffffff\", 0.5)") else {
        panic!()
    };
    assert_eq!(m.argb, 0xff808080);
    let Value::Color(h) = ev("hsl(0, 1, 0.5)") else {
        panic!()
    };
    assert_eq!(h.argb, 0xffff0000);
    assert!(matches!(
        ev("linear(0, 0, 1, 1, [accent, \"#ff0080\"])"),
        Value::Gradient(_)
    ));
}

#[test]
fn zeit() {
    // 2026-10-17 10:04 UTC
    assert_eq!(txt("fmtTime(1792231440, \"EEEE HH:mm\", \"+02:00\")"), "Samstag 12:04");
    assert_eq!(
        txt("fmtTime(1792231440, \"EEE d. MMM\", \"UTC\", \"en\")"),
        "Sat 17. Oct"
    );
    assert_eq!(txt("parseTime(\"2026-10-17T10:04:00Z\")"), "1792231440");
    assert_eq!(txt("fmtAgo(1000, 1000 + 7200)"), "2h");
    assert!(fehler("fmtTime(0, \"HH\", \"Mars/Olympus\")").contains("unknown time zone"));
}

#[test]
fn klare_fehler() {
    assert!(fehler("frobnicate(1)").contains("unknown function 'frobnicate'"));
    assert!(fehler("terminal(\"htop\")").contains("is an action"));
    assert!(fehler("round(1, 2, 3)").contains("takes 1 to 2 arguments"));
    assert!(fehler("map([1], 2)").contains("must be a function"));
    assert!(fehler("random()").contains("only works in handlers"));
    assert!(fehler("unbekannt + 1").contains("unknown name 'unbekannt'"));
    assert!(fehler("fmtNum(1, digits: 2)").contains("only go in canvas"));
}

#[test]
fn budget_stoppt_endlosarbeit() {
    let e = parse_expr("range(1000).map(a => range(1000).map(b => range(1000).map(c => a + b + c)))").unwrap();
    let r = Ev::new(&G).eval(&e, &Scope::default());
    assert!(r.unwrap_err().0.contains("too much work"));
}

trait PipeColor {
    fn pipe_color(self) -> Value;
}

impl PipeColor for Value {
    fn pipe_color(self) -> Value {
        match self {
            Value::Str(s) => Value::Color(kitty_owl::value::Color {
                theme: None,
                argb: kitty_owl::value::parse_hex(&s).unwrap(),
            }),
            v => v,
        }
    }
}

#[allow(dead_code)]
fn unused(_: Map) {}
