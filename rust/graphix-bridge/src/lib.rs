//! Graphix Studio's bridge to the PhotoCraft engine.
//!
//! Everything the Android app does to a document goes through [`Bridge::run`], which forwards a
//! command id and JSON parameters to `photocraft_engine::Session::execute` — the same registry the
//! desktop app's menus, the CLI and the MCP server use. The bridge adds no editing logic of its
//! own: it owns one engine session, renders viewport frames with the engine's CPU compositor
//! (`photocraft_compose`), and wraps results in a small JSON envelope for Kotlin.
//!
//! The JNI surface lives in `jni_exports.rs`, the only module allowed to use `unsafe` (for the
//! `#[unsafe(no_mangle)]` export attribute). This module is safe Rust and is unit-tested on the
//! host.

use std::sync::{Mutex, MutexGuard, OnceLock};

use photocraft_engine::Session;
use serde_json::{Value, json};

mod jni_exports;
pub mod render;

/// Version of this bridge (not of the engine), reported by [`Bridge::info`].
pub const BRIDGE_VERSION: &str = env!("CARGO_PKG_VERSION");

/// One engine session plus reusable scratch memory for frames.
pub struct Bridge {
    session: Session,
    /// Reused RGBA output buffer, so steady-state rendering does not allocate a frame per call.
    frame: Vec<i8>,
}

static BRIDGE: OnceLock<Mutex<Bridge>> = OnceLock::new();

/// The process-wide bridge. A panic inside a previous call poisons the mutex; the session is
/// still structurally valid (the engine's commands are transactional), so the guard is recovered
/// instead of making every later call fail.
pub fn bridge() -> MutexGuard<'static, Bridge> {
    BRIDGE.get_or_init(|| Mutex::new(Bridge::new())).lock().unwrap_or_else(std::sync::PoisonError::into_inner)
}

/// Successful envelope.
fn ok(result: Value, b: &Bridge) -> String {
    json!({"ok": true, "result": result, "revision": b.revision(), "documents": b.session.documents().len()}).to_string()
}

/// Error envelope.
pub fn err(message: impl std::fmt::Display) -> String {
    json!({"ok": false, "error": message.to_string()}).to_string()
}

impl Default for Bridge {
    fn default() -> Self {
        Self::new()
    }
}

impl Bridge {
    /// A bridge with a fresh session (every engine command installed).
    pub fn new() -> Self {
        Self { session: Session::new(), frame: Vec::new() }
    }

    /// Bridge and engine facts for the About screen and diagnostics.
    pub fn info(&self) -> String {
        let commands = photocraft_engine::command_specs().len();
        let ram = photocraft_engine::memory::physical_memory();
        ok(json!({"bridge": BRIDGE_VERSION, "commands": commands, "physicalMemory": ram, "engine": "PhotoCraft"}), self)
    }

    /// Apply background jobs that finished since the last call (filters started as jobs etc.).
    fn sync_jobs(&mut self) {
        let _ = self.session.poll_jobs();
    }

    /// Run engine command `id` with `params` (a JSON object as text).
    pub fn run(&mut self, id: &str, params: &str) -> String {
        let params: Value = if params.trim().is_empty() {
            json!({})
        } else {
            match serde_json::from_str(params) {
                Ok(v) => v,
                Err(e) => return err(format!("invalid JSON parameters for `{id}`: {e}")),
            }
        };
        self.sync_jobs();
        match self.session.execute(id, params) {
            Ok(result) => {
                self.sync_jobs();
                ok(result, self)
            }
            Err(e) => err(e),
        }
    }

    /// The active document as the engine's inspector reports it (layers, history, selection …).
    pub fn inspect(&mut self) -> String {
        self.sync_jobs();
        match self.session.active() {
            Some(st) => {
                let doc = photocraft_engine::inspect::document(st);
                ok(doc, self)
            }
            None => err("no document open"),
        }
    }

    /// Open documents (names, sizes, which one is active).
    pub fn session_info(&self) -> String {
        ok(photocraft_engine::inspect::session(&self.session), self)
    }

    /// Every engine command with its label and parameter description.
    pub fn command_list(&self) -> String {
        let list: Vec<Value> = photocraft_engine::command_specs()
            .iter()
            .map(|c| {
                let disabled = self.session.disabled_reason(c.id);
                json!({"id": c.id, "label": c.label, "params": c.params, "menu": c.menu, "disabled": disabled})
            })
            .collect();
        ok(Value::Array(list), self)
    }

    /// A number that changes whenever the active document (or which document is active) changes.
    pub fn revision(&self) -> i64 {
        match (self.session.active_index(), self.session.active()) {
            (Some(i), Some(st)) => {
                let rev = i64::try_from(st.revision).unwrap_or(i64::MAX >> 8);
                (rev << 8) ^ i64::try_from(i).unwrap_or(0) ^ i64::try_from(st.doc.id.0 & 0xff).unwrap_or(0)
            }
            _ => -1,
        }
    }

    /// Width and height of the active document.
    pub fn document_size(&self) -> Option<(u32, u32)> {
        self.session.active().map(|st| (st.doc.size.width, st.doc.size.height))
    }

    /// Close every document and hand scratch memory back to the system.
    pub fn close_all(&mut self) -> String {
        let n = self.session.documents().len();
        for i in (0..n).rev() {
            let _ = self.session.close(i);
        }
        photocraft_raster::scratch::release();
        self.frame = Vec::new();
        ok(json!({"closed": n}), self)
    }

    /// Release cached memory (called on Android `onTrimMemory`).
    pub fn trim_memory(&mut self) {
        photocraft_raster::scratch::release();
        self.frame = Vec::new();
    }

    /// Render the document area `src` (document pixels, x0 y0 x1 y1) into at most
    /// `out_w`×`out_h` RGBA pixels over a checkerboard of `checker`-pixel cells. Returns the
    /// written size and the pixels (opaque RGBA, row-major).
    pub fn render(&mut self, src: [i32; 4], out_w: u32, out_h: u32, checker: u32) -> Result<(u32, u32, &[i8]), String> {
        self.sync_jobs();
        let st = self.session.active().ok_or("no document open")?;
        let frame = render::render_view(&st.doc, src, out_w, out_h, checker)?;
        self.frame.clear();
        self.frame.extend(frame.pixels.iter().map(|&b| b as i8));
        Ok((frame.width, frame.height, &self.frame))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parse(s: &str) -> Value {
        serde_json::from_str(s).expect("bridge replies are JSON")
    }

    #[test]
    fn a_stroke_changes_the_rendered_pixels_and_undo_restores_them() {
        let mut b = Bridge::new();
        assert_eq!(parse(&b.run("file.new", r#"{"width":64,"height":64,"background":"white"}"#))["ok"], true);
        let before = b.render([0, 0, 64, 64], 64, 64, 8).map(|(_, _, px)| px.to_vec()).expect("renders");
        let r = parse(&b.run("paint.stroke", r##"{"points":[[8,32],[56,32]],"size":10,"hardness":1,"color":"#ff0000"}"##));
        assert_eq!(r["ok"], true, "{r}");
        let after = b.render([0, 0, 64, 64], 64, 64, 8).map(|(_, _, px)| px.to_vec()).expect("renders");
        assert_ne!(before, after, "the stroke is visible");
        assert_eq!(parse(&b.run("edit.undo", "{}"))["ok"], true);
        let undone = b.render([0, 0, 64, 64], 64, 64, 8).map(|(_, _, px)| px.to_vec()).expect("renders");
        assert_eq!(before, undone, "undo restores the canvas");
    }

    #[test]
    fn bad_input_is_an_error_envelope_not_a_panic() {
        let mut b = Bridge::new();
        assert_eq!(parse(&b.run("no.such.command", "{}"))["ok"], false);
        assert_eq!(parse(&b.run("file.new", "{not json"))["ok"], false);
        assert_eq!(parse(&b.inspect())["ok"], false);
        assert!(b.render([0, 0, 10, 10], 10, 10, 8).is_err());
    }
}
