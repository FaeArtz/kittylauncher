//! Software-Compositing: wl_shm-Puffer (ARGB/XRGB8888, Speicher B,G,R,A) in einen Android-
//! Puffer (RGBA_8888, Speicher R,G,B,A). Vormultipliziertes Alpha, wie Wayland es festlegt.

use crate::damage::Rect;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Format {
    Argb8888,
    Xrgb8888,
}

pub struct Dst<'a> {
    pub data: &'a mut [u8],
    /// Bytes pro Zeile.
    pub stride: usize,
    pub width: i32,
    pub height: i32,
}

pub struct Src<'a> {
    pub data: &'a [u8],
    pub stride: usize,
    pub width: i32,
    pub height: i32,
    pub format: Format,
}

/// Füllt `clip` mit einer Farbe (0xRRGGBB, deckend).
pub fn clear(dst: &mut Dst, rgb: u32, clip: &Rect) {
    let px = [(rgb >> 16) as u8, (rgb >> 8) as u8, rgb as u8, 0xff];
    let c = clip.intersect(&Rect::new(0, 0, dst.width, dst.height));
    if c.is_empty() {
        return;
    }
    for y in c.y0 as usize..c.y1 as usize {
        let row = &mut dst.data[y * dst.stride + c.x0 as usize * 4..y * dst.stride + c.x1 as usize * 4];
        for p in row.as_chunks_mut::<4>().0 {
            *p = px;
        }
    }
}

/// Wo `src` bei (x, y) mit `scale` landet, ungeclippt.
pub fn target_rect(width: i32, height: i32, x: i32, y: i32, scale: f64) -> Rect {
    let size = |v: i32| (v as f64 * scale).round() as i32;
    Rect::new(x, y, x + size(width), y + size(height))
}

/// Zeichnet `src` mit linker oberer Ecke bei (x, y) in Zielpixeln, `scale` Zielpixel pro Quellpixel
/// (Ausgabe-Skalierung / Puffer-Skalierung). Nächster Nachbar; geclippt an beiden Puffern und an `clip`.
/// Welches Quellpixel wohin kommt, hängt nicht von `clip` ab: Stück für Stück ergibt dasselbe wie auf einmal.
pub fn blit(dst: &mut Dst, src: &Src, x: i32, y: i32, scale: f64, clip: &Rect) {
    if scale <= 0.0 || src.width <= 0 || src.height <= 0 {
        return;
    }
    let c = target_rect(src.width, src.height, x, y, scale)
        .intersect(&Rect::new(0, 0, dst.width, dst.height))
        .intersect(clip);
    if c.is_empty() {
        return;
    }
    let one_to_one = (scale - 1.0).abs() < 1e-9;
    let from = |d: i32, max: i32| {
        if one_to_one {
            d
        } else {
            ((d as f64 + 0.5) / scale) as i32
        }
        .min(max - 1) as usize
    };
    let n = (c.x1 - c.x0) as usize;
    // Spalten einmal ausrechnen statt für jedes Pixel
    let cols: Vec<usize> = if one_to_one {
        Vec::new()
    } else {
        (c.x0..c.x1).map(|dx| from(dx - x, src.width)).collect()
    };
    let first = from(c.x0 - x, src.width);
    let opaque = src.format == Format::Xrgb8888;
    for dy in c.y0..c.y1 {
        let srow = &src.data[from(dy - y, src.height) * src.stride..][..src.width as usize * 4];
        let srow = srow.as_chunks::<4>().0;
        let at = dy as usize * dst.stride + c.x0 as usize * 4;
        let drow = dst.data[at..at + n * 4].as_chunks_mut::<4>().0;
        if one_to_one {
            let srow = &srow[first..first + n];
            if opaque {
                drow.iter_mut()
                    .zip(srow)
                    .for_each(|(d, s)| *d = [s[2], s[1], s[0], 0xff]);
            } else {
                drow.iter_mut().zip(srow).for_each(|(d, s)| over(d, s));
            }
        } else if opaque {
            drow.iter_mut().zip(&cols).for_each(|(d, &sx)| {
                let s = srow[sx];
                *d = [s[2], s[1], s[0], 0xff];
            });
        } else {
            drow.iter_mut().zip(&cols).for_each(|(d, &sx)| over(d, &srow[sx]));
        }
    }
}

/// Vormultipliziert: out = src + dst·(1−a).
#[inline(always)]
fn over(d: &mut [u8; 4], s: &[u8; 4]) {
    let [b, g, r, a] = *s;
    if a == 255 {
        *d = [r, g, b, 0xff];
    } else if a > 0 || (r | g | b) != 0 {
        let inv = 255 - a as u32;
        let mix = |s: u8, d: u8| (s as u32 + (d as u32 * inv + 127) / 255).min(255) as u8;
        *d = [mix(r, d[0]), mix(g, d[1]), mix(b, d[2]), 0xff];
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ALL: Rect = Rect {
        x0: 0,
        y0: 0,
        x1: 9999,
        y1: 9999,
    };

    fn dst(w: i32, h: i32) -> Vec<u8> {
        vec![0u8; (w * h * 4) as usize]
    }

    fn px(buf: &[u8], w: i32, x: i32, y: i32) -> [u8; 4] {
        let i = ((y * w + x) * 4) as usize;
        buf[i..i + 4].try_into().unwrap()
    }

    #[test]
    fn tauscht_rot_und_blau_und_clippt() {
        let mut out = dst(4, 4);
        let mut d = Dst {
            data: &mut out,
            stride: 16,
            width: 4,
            height: 4,
        };
        clear(&mut d, 0x060409, &ALL);
        // 2×2 Quelle: B,G,R,A = reines Rot, deckend
        let src = [0, 0, 255, 255].repeat(4);
        blit(
            &mut d,
            &Src {
                data: &src,
                stride: 8,
                width: 2,
                height: 2,
                format: Format::Argb8888,
            },
            3,
            3,
            1.0,
            &ALL,
        );
        assert_eq!(px(&out, 4, 3, 3), [255, 0, 0, 255]);
        assert_eq!(px(&out, 4, 2, 2), [6, 4, 9, 255]);
    }

    #[test]
    fn vormultipliziertes_alpha() {
        let mut out = dst(1, 1);
        let mut d = Dst {
            data: &mut out,
            stride: 4,
            width: 1,
            height: 1,
        };
        clear(&mut d, 0xffffff, &ALL);
        // 50 % schwarz vormultipliziert = (0,0,0,128)
        blit(
            &mut d,
            &Src {
                data: &[0, 0, 0, 128],
                stride: 4,
                width: 1,
                height: 1,
                format: Format::Argb8888,
            },
            0,
            0,
            1.0,
            &ALL,
        );
        assert_eq!(px(&out, 1, 0, 0), [127, 127, 127, 255]);
    }

    #[test]
    fn xrgb_ignoriert_alpha() {
        let mut out = dst(1, 1);
        let mut d = Dst {
            data: &mut out,
            stride: 4,
            width: 1,
            height: 1,
        };
        blit(
            &mut d,
            &Src {
                data: &[10, 20, 30, 0],
                stride: 4,
                width: 1,
                height: 1,
                format: Format::Xrgb8888,
            },
            0,
            0,
            1.0,
            &ALL,
        );
        assert_eq!(px(&out, 1, 0, 0), [30, 20, 10, 255]);
    }

    #[test]
    fn skaliert_mal_zwei() {
        let mut out = dst(4, 2);
        let mut d = Dst {
            data: &mut out,
            stride: 16,
            width: 4,
            height: 2,
        };
        // 2×1: links blau, rechts grün
        let src = [255, 0, 0, 255, 0, 255, 0, 255];
        blit(
            &mut d,
            &Src {
                data: &src,
                stride: 8,
                width: 2,
                height: 1,
                format: Format::Argb8888,
            },
            0,
            0,
            2.0,
            &ALL,
        );
        assert_eq!(px(&out, 4, 0, 0), [0, 0, 255, 255]);
        assert_eq!(px(&out, 4, 1, 1), [0, 0, 255, 255]);
        assert_eq!(px(&out, 4, 2, 0), [0, 255, 0, 255]);
        assert_eq!(px(&out, 4, 3, 1), [0, 255, 0, 255]);
    }

    #[test]
    fn ganz_ausserhalb_tut_nichts() {
        let mut out = dst(2, 2);
        let mut d = Dst {
            data: &mut out,
            stride: 8,
            width: 2,
            height: 2,
        };
        blit(
            &mut d,
            &Src {
                data: &[1, 2, 3, 255],
                stride: 4,
                width: 1,
                height: 1,
                format: Format::Argb8888,
            },
            -5,
            9,
            1.0,
            &ALL,
        );
        assert!(out.iter().all(|&b| b == 0));
    }

    /// In Stücken gezeichnet muss exakt dasselbe herauskommen, bei jeder Skalierung und mit Durchsicht.
    #[test]
    fn stueckweise_wie_auf_einmal() {
        let (sw, sh) = (13, 11);
        let data: Vec<u8> = (0..sw * sh * 4).map(|i| (i * 37 % 251) as u8).collect();
        for format in [Format::Argb8888, Format::Xrgb8888] {
            for scale in [1.0, 2.0, 1.5, 0.7] {
                let src = Src {
                    data: &data,
                    stride: sw as usize * 4,
                    width: sw,
                    height: sh,
                    format,
                };
                let paint = |clips: &[Rect]| {
                    let mut out = dst(24, 20);
                    for c in clips {
                        let mut d = Dst {
                            data: &mut out,
                            stride: 96,
                            width: 24,
                            height: 20,
                        };
                        clear(&mut d, 0x204060, c);
                        blit(&mut d, &src, -2, 3, scale, c);
                    }
                    out
                };
                // Stücke überlappen, sind krumm und ragen hinaus
                let parts = [
                    Rect::new(-5, -5, 7, 9),
                    Rect::new(5, 0, 99, 9),
                    Rect::new(0, 8, 11, 99),
                    Rect::new(11, 7, 24, 20),
                ];
                assert!(paint(&[ALL]) == paint(&parts), "{format:?} {scale}");
            }
        }
    }
}
