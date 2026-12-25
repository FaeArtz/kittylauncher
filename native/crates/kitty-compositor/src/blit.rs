//! Software-Compositing: wl_shm-Puffer (ARGB/XRGB8888, Speicher B,G,R,A) in einen Android-
//! Puffer (RGBA_8888, Speicher R,G,B,A). Vormultipliziertes Alpha, wie Wayland es festlegt.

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

/// Füllt den ganzen Puffer mit einer Farbe (0xRRGGBB, deckend).
pub fn clear(dst: &mut Dst, rgb: u32) {
    let px = [(rgb >> 16) as u8, (rgb >> 8) as u8, rgb as u8, 0xff];
    for y in 0..dst.height as usize {
        let row = &mut dst.data[y * dst.stride..y * dst.stride + dst.width as usize * 4];
        for p in row.as_chunks_mut::<4>().0 {
            p.copy_from_slice(&px);
        }
    }
}

/// Zeichnet `src` mit linker oberer Ecke bei (x, y) in Zielpixeln, `scale` Zielpixel pro Quellpixel
/// (Ausgabe-Skalierung / Puffer-Skalierung). Nächster Nachbar; geclippt an beiden Puffern.
pub fn blit(dst: &mut Dst, src: &Src, x: i32, y: i32, scale: f64) {
    if scale <= 0.0 || src.width <= 0 || src.height <= 0 {
        return;
    }
    let out_w = (src.width as f64 * scale).round() as i32;
    let out_h = (src.height as f64 * scale).round() as i32;
    let x0 = x.max(0);
    let y0 = y.max(0);
    let x1 = (x + out_w).min(dst.width);
    let y1 = (y + out_h).min(dst.height);
    if x0 >= x1 || y0 >= y1 {
        return;
    }
    let opaque = src.format == Format::Xrgb8888;
    let one_to_one = (scale - 1.0).abs() < 1e-9;
    for dy in y0..y1 {
        let sy = if one_to_one {
            dy - y
        } else {
            (((dy - y) as f64 + 0.5) / scale) as i32
        }
        .min(src.height - 1);
        let srow = &src.data[sy as usize * src.stride..];
        let drow = &mut dst.data[dy as usize * dst.stride..];
        for dx in x0..x1 {
            let sx = if one_to_one {
                dx - x
            } else {
                (((dx - x) as f64 + 0.5) / scale) as i32
            }
            .min(src.width - 1);
            let s = &srow[sx as usize * 4..sx as usize * 4 + 4];
            let d = &mut drow[dx as usize * 4..dx as usize * 4 + 4];
            let (b, g, r) = (s[0] as u32, s[1] as u32, s[2] as u32);
            let a = if opaque { 255 } else { s[3] as u32 };
            if a == 255 {
                d.copy_from_slice(&[r as u8, g as u8, b as u8, 0xff]);
            } else if a > 0 || (r | g | b) != 0 {
                // vormultipliziert: out = src + dst·(1−a)
                let inv = 255 - a;
                let mix = |s: u32, d: u8| (s + (d as u32 * inv + 127) / 255).min(255) as u8;
                d[0] = mix(r, d[0]);
                d[1] = mix(g, d[1]);
                d[2] = mix(b, d[2]);
                d[3] = 0xff;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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
        clear(&mut d, 0x060409);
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
        clear(&mut d, 0xffffff);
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
        );
        assert!(out.iter().all(|&b| b == 0));
    }
}
