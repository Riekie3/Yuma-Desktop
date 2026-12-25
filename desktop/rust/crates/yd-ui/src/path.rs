// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Adapted from the owner's TaskIsland, ti-ui/src/geometry.rs (v2.0.0).

//! The path text of an icon ("M12,21.35l-1.45,-1.32 …") as a list of absolute drawing steps.
//! `build.rs` uses this file too, so the program holds the steps and never the text.

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Op {
    Move(f32, f32),
    Line(f32, f32),
    /// First control point, second control point, end.
    Cubic([f32; 6]),
    /// Control point, end.
    Quad([f32; 4]),
    Arc {
        rx: f32,
        ry: f32,
        rotation: f32,
        large: bool,
        sweep: bool,
        x: f32,
        y: f32,
    },
    Close,
}

/// Reads SVG path text, as Android's vector drawables use it. `Err` says where it went wrong.
pub fn parse(input: &str) -> Result<Vec<Op>, String> {
    let mut cursor = Cursor { bytes: input.as_bytes(), pos: 0 };
    let mut ops = Vec::new();
    let mut at = (0.0f32, 0.0f32);
    let mut start = (0.0f32, 0.0f32);
    // The last control point of a curve just drawn, which S and T mirror.
    let mut cubic: Option<(f32, f32)> = None;
    let mut quad: Option<(f32, f32)> = None;
    let mut repeat: Option<u8> = None;
    let mut open = false;

    loop {
        cursor.skip();
        let Some(next) = cursor.peek() else { break };
        let command = if next.is_ascii_alphabetic() {
            cursor.pos += 1;
            next
        } else {
            repeat.ok_or_else(|| cursor.error("expected a command"))?
        };
        let relative = command.is_ascii_lowercase();
        let base = if relative { at } else { (0.0, 0.0) };
        let kind = command.to_ascii_uppercase();
        if ops.is_empty() && kind != b'M' {
            return Err(cursor.error("a path starts with M"));
        }
        // Drawing on after Z, without M, starts a new figure where the old one started.
        if !open && !matches!(kind, b'M' | b'Z') {
            ops.push(Op::Move(at.0, at.1));
            open = true;
        }
        let (mut next_cubic, mut next_quad) = (None, None);
        repeat = Some(command);
        match kind {
            b'M' => {
                at = cursor.point(base)?;
                start = at;
                open = true;
                ops.push(Op::Move(at.0, at.1));
                // Further pairs after M are lines.
                repeat = Some(if relative { b'l' } else { b'L' });
            }
            b'L' => {
                at = cursor.point(base)?;
                ops.push(Op::Line(at.0, at.1));
            }
            b'H' => {
                at.0 = cursor.number()? + base.0;
                ops.push(Op::Line(at.0, at.1));
            }
            b'V' => {
                at.1 = cursor.number()? + base.1;
                ops.push(Op::Line(at.0, at.1));
            }
            b'C' | b'S' => {
                let first = if kind == b'C' { cursor.point(base)? } else { mirrored(cubic, at) };
                let second = cursor.point(base)?;
                at = cursor.point(base)?;
                next_cubic = Some(second);
                ops.push(Op::Cubic([first.0, first.1, second.0, second.1, at.0, at.1]));
            }
            b'Q' | b'T' => {
                let control = if kind == b'Q' { cursor.point(base)? } else { mirrored(quad, at) };
                at = cursor.point(base)?;
                next_quad = Some(control);
                ops.push(Op::Quad([control.0, control.1, at.0, at.1]));
            }
            b'A' => {
                let rx = cursor.number()?.abs();
                let ry = cursor.number()?.abs();
                let rotation = cursor.number()?;
                let large = cursor.flag()?;
                let sweep = cursor.flag()?;
                at = cursor.point(base)?;
                ops.push(if rx == 0.0 || ry == 0.0 {
                    Op::Line(at.0, at.1)
                } else {
                    Op::Arc { rx, ry, rotation, large, sweep, x: at.0, y: at.1 }
                });
            }
            b'Z' => {
                if open {
                    ops.push(Op::Close);
                }
                open = false;
                at = start;
                repeat = None;
            }
            _ => return Err(cursor.error("unknown command")),
        }
        cubic = next_cubic;
        quad = next_quad;
    }
    Ok(ops)
}

fn mirrored(control: Option<(f32, f32)>, at: (f32, f32)) -> (f32, f32) {
    control.map_or(at, |c| (2.0 * at.0 - c.0, 2.0 * at.1 - c.1))
}

struct Cursor<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl Cursor<'_> {
    fn peek(&self) -> Option<u8> {
        self.bytes.get(self.pos).copied()
    }

    fn skip(&mut self) {
        while matches!(self.peek(), Some(b' ' | b'\t' | b'\r' | b'\n' | b',')) {
            self.pos += 1;
        }
    }

    fn take(&mut self, wanted: impl Fn(u8) -> bool) -> bool {
        let found = self.peek().is_some_and(wanted);
        if found {
            self.pos += 1;
        }
        found
    }

    fn digits(&mut self) -> bool {
        let mut any = false;
        while self.take(|b| b.is_ascii_digit()) {
            any = true;
        }
        any
    }

    /// One number. "1.5.5" is two, "1-2" is two.
    fn number(&mut self) -> Result<f32, String> {
        self.skip();
        let from = self.pos;
        self.take(|b| b == b'+' || b == b'-');
        let mut any = self.digits();
        if self.take(|b| b == b'.') {
            any |= self.digits();
        }
        if !any {
            return Err(self.error("expected a number"));
        }
        let before = self.pos;
        if self.take(|b| b == b'e' || b == b'E') {
            self.take(|b| b == b'+' || b == b'-');
            if !self.digits() {
                self.pos = before;
            }
        }
        std::str::from_utf8(&self.bytes[from..self.pos])
            .ok()
            .and_then(|text| text.parse::<f32>().ok())
            .filter(|value| value.is_finite())
            .ok_or_else(|| self.error("not a number"))
    }

    fn point(&mut self, base: (f32, f32)) -> Result<(f32, f32), String> {
        let x = self.number()?;
        let y = self.number()?;
        Ok((x + base.0, y + base.1))
    }

    /// The one-digit flags of an arc, which may touch what follows ("0 011,1").
    fn flag(&mut self) -> Result<bool, String> {
        self.skip();
        match self.peek() {
            Some(flag @ (b'0' | b'1')) => {
                self.pos += 1;
                Ok(flag == b'1')
            }
            _ => Err(self.error("expected 0 or 1")),
        }
    }

    fn error(&self, message: &str) -> String {
        format!("{message} at byte {}", self.pos)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn relative_commands_and_repeats_become_absolute_steps() {
        assert_eq!(
            parse("M12,21l-1,-1 2,0H3v4z"),
            Ok(vec![
                Op::Move(12.0, 21.0),
                Op::Line(11.0, 20.0),
                Op::Line(13.0, 20.0),
                Op::Line(3.0, 20.0),
                Op::Line(3.0, 24.0),
                Op::Close,
            ])
        );
        // Pairs after m are relative lines.
        assert_eq!(parse("m1,1 2,2"), Ok(vec![Op::Move(1.0, 1.0), Op::Line(3.0, 3.0)]));
    }

    #[test]
    fn numbers_may_touch_each_other() {
        assert_eq!(parse("M.5.5L-1.5-2e1"), Ok(vec![Op::Move(0.5, 0.5), Op::Line(-1.5, -20.0)]));
        // Arc flags written without space between them and the point.
        assert_eq!(
            parse("M0,0a2,3 0 011,1"),
            Ok(vec![
                Op::Move(0.0, 0.0),
                Op::Arc { rx: 2.0, ry: 3.0, rotation: 0.0, large: false, sweep: true, x: 1.0, y: 1.0 },
            ])
        );
    }

    #[test]
    fn smooth_curves_mirror_the_control_point_before_them() {
        let ops = parse("M0,0C0,1 1,2 2,2S4,3 5,0Q6,6 7,0T9,0").expect("a path");
        assert_eq!(ops[2], Op::Cubic([3.0, 2.0, 4.0, 3.0, 5.0, 0.0]));
        assert_eq!(ops[4], Op::Quad([8.0, -6.0, 9.0, 0.0]));
        // With no curve before it, the control point is where the pen is.
        assert_eq!(parse("M1,1T3,3").expect("a path")[1], Op::Quad([1.0, 1.0, 3.0, 3.0]));
    }

    #[test]
    fn drawing_on_after_close_starts_a_figure_at_the_old_start() {
        assert_eq!(
            parse("M1,1L2,2zl1,0"),
            Ok(vec![
                Op::Move(1.0, 1.0),
                Op::Line(2.0, 2.0),
                Op::Close,
                Op::Move(1.0, 1.0),
                Op::Line(2.0, 1.0)
            ])
        );
    }

    #[test]
    fn broken_text_is_refused() {
        for bad in ["L1,1", "1,1", "M1", "M1,1X2,2", "M0,0A1,1 0 2 0 1,1", "M1,1z3,3", "M-,1"] {
            assert!(parse(bad).is_err(), "{bad}");
        }
        assert_eq!(parse("  "), Ok(Vec::new()));
    }
}
