//! zwp_text_input_v3, nur die Richtung Compositor → App: fertigen Text einfügen (`commit_string`).
//!
//! Smithays eigene Umsetzung reicht alles an eine Eingabemethode (input-method-v2) weiter und verwirft
//! es ohne eine. Bei uns ist die Eingabemethode die Android-Tastatur, darum hier selbst: so kommen
//! Zeichen an, die im Tastaturlayout fehlen (Emoji, andere Schriften), ohne Keymap-Tricks.

use smithay::reexports::wayland_protocols::wp::text_input::zv3::server::{
    zwp_text_input_manager_v3::{self, ZwpTextInputManagerV3},
    zwp_text_input_v3::{self, ZwpTextInputV3},
};
use smithay::reexports::wayland_server::backend::ClientId;
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::reexports::wayland_server::{Client, DataInit, Dispatch, DisplayHandle, GlobalDispatch, New, Resource};

use crate::state::State;

struct Instance {
    obj: ZwpTextInputV3,
    /// Zahl der `commit`-Requests; `done` muss sie als Serial tragen.
    commits: u32,
    pending: Option<bool>,
    enabled: bool,
    entered: Option<WlSurface>,
}

#[derive(Default)]
pub struct TextInputs {
    list: Vec<Instance>,
    focus: Option<WlSurface>,
}

impl TextInputs {
    pub fn global(dh: &DisplayHandle) {
        dh.create_global::<State, ZwpTextInputManagerV3, ()>(1, ());
    }

    /// Tastaturfokus gewechselt: `leave` an die alte Fläche, `enter` an die neue (nur für Text-Inputs
    /// desselben Clients, wie das Protokoll es will).
    pub fn set_focus(&mut self, surface: Option<&WlSurface>) {
        self.focus = surface.cloned();
        for ti in &mut self.list {
            enter_or_leave(ti, surface);
        }
    }

    /// Fügt `text` in die aktive Eingabe der fokussierten App ein. `false`: keine App hört zu.
    pub fn commit_string(&mut self, text: &str) -> bool {
        let Some(ti) = self.list.iter().find(|t| t.enabled && t.entered.is_some()) else {
            return false;
        };
        ti.obj.commit_string(Some(text.to_string()));
        ti.obj.done(ti.commits);
        true
    }

}

fn enter_or_leave(ti: &mut Instance, surface: Option<&WlSurface>) {
    if let Some(old) = &ti.entered
        && Some(old) != surface
    {
        if old.is_alive() {
            ti.obj.leave(old);
        }
        ti.entered = None;
        // Nach leave gilt die Eingabe als aus, bis die App sie wieder einschaltet
        ti.enabled = false;
        ti.pending = None;
    }
    if ti.entered.is_none()
        && let Some(s) = surface
        && s.id().same_client_as(&ti.obj.id())
    {
        ti.obj.enter(s);
        ti.entered = Some(s.clone());
    }
}

impl GlobalDispatch<ZwpTextInputManagerV3, ()> for State {
    fn bind(
        _state: &mut State,
        _dh: &DisplayHandle,
        _client: &Client,
        resource: New<ZwpTextInputManagerV3>,
        _data: &(),
        data_init: &mut DataInit<'_, State>,
    ) {
        data_init.init(resource, ());
    }
}

impl Dispatch<ZwpTextInputManagerV3, ()> for State {
    fn request(
        state: &mut State,
        _client: &Client,
        _resource: &ZwpTextInputManagerV3,
        request: zwp_text_input_manager_v3::Request,
        _data: &(),
        _dh: &DisplayHandle,
        data_init: &mut DataInit<'_, State>,
    ) {
        if let zwp_text_input_manager_v3::Request::GetTextInput { id, .. } = request {
            let obj = data_init.init(id, ());
            let mut ti = Instance {
                obj,
                commits: 0,
                pending: None,
                enabled: false,
                entered: None,
            };
            let focus = state.text_inputs.focus.clone();
            enter_or_leave(&mut ti, focus.as_ref());
            state.text_inputs.list.push(ti);
        }
    }
}

impl Dispatch<ZwpTextInputV3, ()> for State {
    fn request(
        state: &mut State,
        _client: &Client,
        resource: &ZwpTextInputV3,
        request: zwp_text_input_v3::Request,
        _data: &(),
        _dh: &DisplayHandle,
        _data_init: &mut DataInit<'_, State>,
    ) {
        let Some(ti) = state.text_inputs.list.iter_mut().find(|t| t.obj == *resource) else {
            return;
        };
        match request {
            zwp_text_input_v3::Request::Enable => ti.pending = Some(true),
            zwp_text_input_v3::Request::Disable => ti.pending = Some(false),
            zwp_text_input_v3::Request::Commit => {
                ti.commits = ti.commits.wrapping_add(1);
                if let Some(on) = ti.pending.take() {
                    ti.enabled = on;
                }
            }
            zwp_text_input_v3::Request::Destroy => {
                state.text_inputs.list.retain(|t| t.obj != *resource);
            }
            // Umgebungstext, Inhaltstyp, Cursor: brauchen wir (noch) nicht
            _ => {}
        }
    }

    fn destroyed(state: &mut State, _client: ClientId, resource: &ZwpTextInputV3, _data: &()) {
        state.text_inputs.list.retain(|t| t.obj != *resource);
    }
}
