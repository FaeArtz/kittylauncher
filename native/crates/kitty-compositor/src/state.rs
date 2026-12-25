//! Smithay-Zustand und Handler. Läuft komplett im Compositor-Thread (calloop).

use std::time::{Duration, Instant};

use smithay::backend::renderer::utils::{RendererSurfaceStateUserData, on_commit_buffer_handler};
use smithay::desktop::{PopupKind, PopupManager, Window, WindowSurfaceType, find_popup_root_surface};
use smithay::input::keyboard::{FilterResult, Keycode, XkbConfig};
use smithay::input::pointer::{AxisFrame, ButtonEvent, CursorImageStatus, MotionEvent};
use smithay::input::{Seat, SeatHandler, SeatState};
use smithay::output::{Mode as OutputMode, Output, PhysicalProperties, Scale, Subpixel};
use smithay::reexports::calloop::LoopSignal;
use smithay::reexports::wayland_protocols::xdg::decoration::zv1::server::zxdg_toplevel_decoration_v1::Mode as DecorationMode;
use smithay::reexports::wayland_protocols::xdg::shell::server::xdg_toplevel;
use smithay::reexports::wayland_server::backend::{ClientData, ClientId, DisconnectReason};
use smithay::reexports::wayland_server::protocol::{wl_buffer, wl_seat, wl_shm, wl_surface::WlSurface};
use smithay::reexports::wayland_server::{Client, DisplayHandle, Resource};
use smithay::utils::{Logical, Point, SERIAL_COUNTER, Serial, Size, Transform};
use smithay::wayland::buffer::BufferHandler;
use smithay::wayland::compositor::{
    CompositorClientState, CompositorHandler, CompositorState, TraversalAction, get_parent, is_sync_subsurface,
    send_surface_state, with_states, with_surface_tree_downward,
};
use smithay::wayland::output::{OutputHandler, OutputManagerState};
use smithay::wayland::seat::WaylandFocus;
use smithay::wayland::selection::SelectionHandler;
use smithay::wayland::selection::data_device::{
    ClientDndGrabHandler, DataDeviceHandler, DataDeviceState, ServerDndGrabHandler, set_data_device_focus,
};
use smithay::wayland::shell::xdg::decoration::{XdgDecorationHandler, XdgDecorationState};
use smithay::wayland::shell::xdg::{
    PopupSurface, PositionerState, ToplevelSurface, XdgShellHandler, XdgShellState, XdgToplevelSurfaceData,
};
use smithay::wayland::shm::{ShmHandler, ShmState, with_buffer_contents};
use smithay::wayland::viewporter::ViewporterState;
use smithay::{
    delegate_compositor, delegate_data_device, delegate_output, delegate_seat, delegate_shm, delegate_viewporter,
    delegate_xdg_decoration, delegate_xdg_shell,
};

use crate::blit::{self, Dst, Format, Src};
use crate::keymap::{CharMap, KEY_LEFTSHIFT, KEY_RIGHTALT};
use crate::{Host, Target};

/// Hintergrund hinter Fenstern (finn-term).
const BACKGROUND: u32 = 0x060409;

pub struct Win {
    pub id: u32,
    pub window: Window,
    pub target: Option<Box<dyn Target>>,
    /// Größe des Android-Fensters in Pixeln.
    pub px: (i32, i32),
    pub dirty: bool,
    pub title: String,
    pub app_id: String,
    pub announced: bool,
}

impl Win {
    fn toplevel(&self) -> &ToplevelSurface {
        self.window.toplevel().expect("nur Wayland-Fenster")
    }
}

pub struct State {
    pub dh: DisplayHandle,
    pub signal: LoopSignal,
    pub start: Instant,
    pub host: Box<dyn Host>,

    pub compositor_state: CompositorState,
    pub xdg_shell_state: XdgShellState,
    pub shm_state: ShmState,
    /// Hält das Global am Leben.
    pub _output_manager_state: OutputManagerState,
    pub seat_state: SeatState<State>,
    pub data_device_state: DataDeviceState,
    /// Hält das Global am Leben.
    pub _decoration_state: XdgDecorationState,
    /// Hält das Global am Leben.
    pub _viewporter_state: ViewporterState,
    pub popups: PopupManager,
    pub seat: Seat<State>,
    pub output: Output,

    pub wins: Vec<Win>,
    next_id: u32,
    /// Ausgabe-Skalierung: so viele Pixel pro logischem Pixel.
    pub scale: i32,
    /// Größe für Fenster, deren Android-Fenster noch nicht da ist.
    pub default_px: (i32, i32),
    pub charmap: Option<CharMap>,
    pub layout: String,
    pub xkb_include: std::path::PathBuf,
}

#[derive(Default)]
pub struct ClientState {
    pub compositor_state: CompositorClientState,
}

impl ClientData for ClientState {
    fn initialized(&self, _client_id: ClientId) {}
    fn disconnected(&self, _client_id: ClientId, _reason: DisconnectReason) {}
}

/// Regeln für die Tastatur: auf Android unser Mini-Datenordner, auf dem Host die System-Daten.
fn xkb_config(layout: &str) -> XkbConfig<'_> {
    XkbConfig {
        rules: if cfg!(target_os = "android") {
            crate::keymap::RULES
        } else {
            ""
        },
        layout,
        ..Default::default()
    }
}

impl State {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        dh: DisplayHandle,
        signal: LoopSignal,
        host: Box<dyn Host>,
        scale: i32,
        default_px: (i32, i32),
        layout: String,
        xkb_include: std::path::PathBuf,
    ) -> Result<State, String> {
        let compositor_state = CompositorState::new::<State>(&dh);
        let xdg_shell_state = XdgShellState::new::<State>(&dh);
        let shm_state = ShmState::new::<State>(&dh, vec![]);
        let output_manager_state = OutputManagerState::new_with_xdg_output::<State>(&dh);
        let mut seat_state = SeatState::new();
        let data_device_state = DataDeviceState::new::<State>(&dh);
        let decoration_state = XdgDecorationState::new::<State>(&dh);
        let viewporter_state = ViewporterState::new::<State>(&dh);

        let mut seat: Seat<State> = seat_state.new_wl_seat(&dh, "kitty");
        seat.add_keyboard(xkb_config(&layout), 400, 30)
            .map_err(|e| format!("Tastatur: {e:?}"))?;
        seat.add_pointer();

        let output = Output::new(
            "kitty-0".into(),
            PhysicalProperties {
                size: (0, 0).into(),
                subpixel: Subpixel::Unknown,
                make: "kittylauncher".into(),
                model: "phone".into(),
            },
        );
        let _global = output.create_global::<State>(&dh);
        let mode = OutputMode {
            size: default_px.into(),
            refresh: 60_000,
        };
        output.change_current_state(Some(mode), None, Some(Scale::Integer(scale)), Some((0, 0).into()));
        output.set_preferred(mode);

        let charmap = CharMap::build(&xkb_include, &layout);
        Ok(State {
            dh,
            signal,
            start: Instant::now(),
            host,
            compositor_state,
            xdg_shell_state,
            shm_state,
            _output_manager_state: output_manager_state,
            seat_state,
            data_device_state,
            _decoration_state: decoration_state,
            _viewporter_state: viewporter_state,
            popups: PopupManager::default(),
            seat,
            output,
            wins: Vec::new(),
            next_id: 1,
            scale,
            default_px,
            charmap,
            layout,
            xkb_include,
        })
    }

    pub fn now_ms(&self) -> u32 {
        self.start.elapsed().as_millis() as u32
    }

    fn logical_size(&self, px: (i32, i32)) -> Size<i32, Logical> {
        (px.0.max(1) / self.scale, px.1.max(1) / self.scale).into()
    }

    pub fn win_mut(&mut self, id: u32) -> Option<&mut Win> {
        self.wins.iter_mut().find(|w| w.id == id)
    }

    fn win_index_for_root(&self, root: &WlSurface) -> Option<usize> {
        self.wins.iter().position(|w| w.toplevel().wl_surface() == root)
    }

    /// Größe für ein Fenster festlegen (Android-Pixel) und dem Client mitteilen.
    pub fn configure(&mut self, id: u32, px: (i32, i32)) {
        let size = self.logical_size(px);
        if let Some(w) = self.win_mut(id) {
            w.px = px;
            w.dirty = true;
            let t = w.toplevel().clone();
            t.with_pending_state(|s| s.size = Some(size));
            if t.is_initial_configure_sent() {
                t.send_pending_configure();
            }
        }
    }

    pub fn set_scale(&mut self, scale: i32) {
        self.scale = scale.clamp(1, 4);
        self.output
            .change_current_state(None, None, Some(Scale::Integer(self.scale)), None);
        let all: Vec<(u32, (i32, i32))> = self.wins.iter().map(|w| (w.id, w.px)).collect();
        for (id, px) in all {
            self.configure(id, px);
        }
    }

    pub fn set_layout(&mut self, layout: String) {
        if let Some(kb) = self.seat.get_keyboard()
            && kb.set_xkb_config(self, xkb_config(&layout)).is_ok()
        {
            self.charmap = CharMap::build(&self.xkb_include, &layout);
            self.layout = layout;
        }
    }

    pub fn focus(&mut self, id: Option<u32>) {
        let surface = id
            .and_then(|id| self.wins.iter().find(|w| w.id == id))
            .map(|w| w.toplevel().wl_surface().clone());
        for w in &self.wins {
            let active = Some(w.id) == id;
            w.window.set_activated(active);
            if w.toplevel().is_initial_configure_sent() {
                w.toplevel().send_pending_configure();
            }
        }
        if let Some(kb) = self.seat.get_keyboard() {
            kb.set_focus(self, surface, SERIAL_COUNTER.next_serial());
        }
    }

    pub fn close(&mut self, id: u32) {
        if let Some(w) = self.wins.iter().find(|w| w.id == id) {
            w.toplevel().send_close();
        }
    }

    // ---- Eingabe ----

    pub fn key(&mut self, evdev: u32, pressed: bool) {
        let Some(kb) = self.seat.get_keyboard() else { return };
        let state = if pressed {
            smithay::backend::input::KeyState::Pressed
        } else {
            smithay::backend::input::KeyState::Released
        };
        let time = self.now_ms();
        kb.input::<(), _>(
            self,
            Keycode::new(evdev + 8),
            state,
            SERIAL_COUNTER.next_serial(),
            time,
            |_, _, _| FilterResult::Forward,
        );
    }

    /// Text von der Bildschirmtastatur: jedes Zeichen als Tastendruck im aktuellen Layout.
    /// Gibt zurück, was sich nicht tippen ließ (z. B. Emoji).
    pub fn text(&mut self, text: &str) -> String {
        let mut missing = String::new();
        for c in text.chars() {
            let press = match c {
                '\n' | '\r' => Some(crate::keymap::Press {
                    key: 28,
                    shift: false,
                    altgr: false,
                }),
                '\t' => Some(crate::keymap::Press {
                    key: 15,
                    shift: false,
                    altgr: false,
                }),
                _ => self.charmap.as_ref().and_then(|m| m.get(c)),
            };
            let Some(p) = press else {
                missing.push(c);
                continue;
            };
            if p.shift {
                self.key(KEY_LEFTSHIFT, true);
            }
            if p.altgr {
                self.key(KEY_RIGHTALT, true);
            }
            self.key(p.key, true);
            self.key(p.key, false);
            if p.altgr {
                self.key(KEY_RIGHTALT, false);
            }
            if p.shift {
                self.key(KEY_LEFTSHIFT, false);
            }
        }
        missing
    }

    /// Android-Pixel im Fenster `id` → logischer Punkt relativ zum Toplevel-Surface.
    fn window_point(&self, id: u32, x: f64, y: f64) -> Option<(usize, Point<f64, Logical>)> {
        let i = self.wins.iter().position(|w| w.id == id)?;
        let geo = self.wins[i].window.geometry();
        let s = self.scale as f64;
        Some((i, Point::from((x / s, y / s)) + geo.loc.to_f64()))
    }

    pub fn pointer_motion(&mut self, id: u32, x: f64, y: f64) {
        let Some((i, p)) = self.window_point(id, x, y) else {
            return;
        };
        let focus = self.wins[i]
            .window
            .surface_under(p, WindowSurfaceType::ALL)
            .map(|(s, origin)| (s, origin.to_f64()));
        let Some(pointer) = self.seat.get_pointer() else { return };
        let time = self.now_ms();
        pointer.motion(
            self,
            focus,
            &MotionEvent {
                location: p,
                serial: SERIAL_COUNTER.next_serial(),
                time,
            },
        );
        pointer.frame(self);
    }

    pub fn pointer_button(&mut self, id: u32, button: u32, pressed: bool) {
        if pressed
            && self
                .seat
                .get_keyboard()
                .and_then(|k| k.current_focus())
                .is_none_or(|f| {
                    self.wins
                        .iter()
                        .find(|w| w.id == id)
                        .is_none_or(|w| w.toplevel().wl_surface() != &f)
                })
        {
            self.focus(Some(id));
        }
        let Some(pointer) = self.seat.get_pointer() else { return };
        let state = if pressed {
            smithay::backend::input::ButtonState::Pressed
        } else {
            smithay::backend::input::ButtonState::Released
        };
        let time = self.now_ms();
        pointer.button(
            self,
            &ButtonEvent {
                serial: SERIAL_COUNTER.next_serial(),
                time,
                button,
                state,
            },
        );
        pointer.frame(self);
    }

    /// `dx`/`dy` in logischen Pixeln, wie ein Touchpad.
    pub fn pointer_scroll(&mut self, dx: f64, dy: f64) {
        let Some(pointer) = self.seat.get_pointer() else { return };
        use smithay::backend::input::{Axis, AxisSource};
        let mut frame = AxisFrame::new(self.now_ms()).source(AxisSource::Finger);
        if dx != 0.0 {
            frame = frame.value(Axis::Horizontal, dx);
        }
        if dy != 0.0 {
            frame = frame.value(Axis::Vertical, dy);
        }
        pointer.axis(self, frame);
        pointer.frame(self);
    }

    // ---- Zeichnen ----

    /// Zeichnet geänderte Fenster mit Ziel und schickt allen sichtbaren ihre Frame-Callbacks.
    pub fn tick(&mut self) {
        let scale = self.scale;
        let output = self.output.clone();
        let elapsed = self.start.elapsed();
        for w in &mut self.wins {
            let Some(target) = w.target.as_mut() else { continue };
            if w.dirty {
                w.dirty = false;
                let window = &w.window;
                let ok = target.present(&mut |dst| draw_window(dst, window, scale));
                if !ok {
                    w.target = None;
                    continue;
                }
            }
            w.window
                .send_frame(&output, elapsed, Some(Duration::ZERO), |_, _| Some(output.clone()));
        }
    }
}

/// Jede Fläche im Baum liegt auf unserem einzigen Output; dazu die bevorzugte Puffer-Skalierung (wl_surface v6).
fn enter_output(output: &Output, surface: &WlSurface, scale: i32) {
    smithay::desktop::utils::with_surfaces_surface_tree(surface, |s, states| {
        output.enter(s);
        send_surface_state(s, states, scale, Transform::Normal);
    });
}

/// Toplevel samt Unterflächen und Popups in einen Android-Puffer; Ursprung = Fenstergeometrie.
fn draw_window(dst: &mut Dst, window: &Window, scale: i32) {
    blit::clear(dst, BACKGROUND);
    let Some(root) = window.wl_surface() else { return };
    let geo = window.geometry();
    let origin = Point::<i32, Logical>::from((0, 0)) - geo.loc;
    draw_tree(dst, &root, origin, scale);
    for (popup, loc) in PopupManager::popups_for_surface(&root) {
        let offset = geo.loc + loc - popup.geometry().loc;
        draw_tree(dst, popup.wl_surface(), origin + offset, scale);
    }
}

fn draw_tree(dst: &mut Dst, surface: &WlSurface, location: Point<i32, Logical>, scale: i32) {
    with_surface_tree_downward(
        surface,
        location,
        |_, states, loc| match states
            .data_map
            .get::<RendererSurfaceStateUserData>()
            .and_then(|d| d.lock().unwrap().view())
        {
            Some(view) => TraversalAction::DoChildren(*loc + view.offset),
            None => TraversalAction::SkipChildren,
        },
        |_, states, loc| {
            let Some(data) = states.data_map.get::<RendererSurfaceStateUserData>() else {
                return;
            };
            let data = data.lock().unwrap();
            let (Some(view), Some(buffer)) = (data.view(), data.buffer()) else {
                return;
            };
            let loc = *loc + view.offset;
            let _ = with_buffer_contents(buffer, |ptr, len, bd| {
                let format = match bd.format {
                    wl_shm::Format::Argb8888 => Format::Argb8888,
                    wl_shm::Format::Xrgb8888 => Format::Xrgb8888,
                    _ => return,
                };
                let start = bd.offset.max(0) as usize;
                let needed = bd.stride as usize * bd.height as usize;
                if bd.width <= 0 || bd.height <= 0 || start + needed > len {
                    return;
                }
                // SAFETY: Bereich liegt im gemappten Pool (oben geprüft), lesen genügt.
                let pixels = unsafe { std::slice::from_raw_parts(ptr.add(start), needed) };
                let src = Src {
                    data: pixels,
                    stride: bd.stride as usize,
                    width: bd.width,
                    height: bd.height,
                    format,
                };
                // Zielgröße in Pixeln / Puffergröße: deckt buffer_scale und Viewporter ab.
                let s = view.dst.w as f64 * scale as f64 / bd.width as f64;
                blit::blit(dst, &src, loc.x * scale, loc.y * scale, s);
            });
        },
        |_, _, _| true,
    );
}

// ---- Handler ----

impl CompositorHandler for State {
    fn compositor_state(&mut self) -> &mut CompositorState {
        &mut self.compositor_state
    }

    fn client_compositor_state<'a>(&self, client: &'a Client) -> &'a CompositorClientState {
        &client.get_data::<ClientState>().unwrap().compositor_state
    }

    fn commit(&mut self, surface: &WlSurface) {
        on_commit_buffer_handler::<Self>(surface);
        if is_sync_subsurface(surface) {
            return;
        }
        let mut root = surface.clone();
        while let Some(parent) = get_parent(&root) {
            root = parent;
        }
        if let Some(i) = self.win_index_for_root(&root) {
            let w = &mut self.wins[i];
            w.window.on_commit();
            w.dirty = true;
            enter_output(&self.output, &root, self.scale);
            let initial_sent = with_states(&root, |states| {
                states
                    .data_map
                    .get::<XdgToplevelSurfaceData>()
                    .unwrap()
                    .lock()
                    .unwrap()
                    .initial_configure_sent
            });
            if !initial_sent {
                w.toplevel().send_configure();
            }
        }
        self.popups.commit(surface);
        if let Some(popup) = self.popups.find_popup(surface) {
            if let PopupKind::Xdg(ref xdg) = popup
                && !xdg.is_initial_configure_sent()
            {
                let _ = xdg.send_configure();
            }
            if let Ok(root) = find_popup_root_surface(&popup) {
                enter_output(&self.output, popup.wl_surface(), self.scale);
                if let Some(i) = self.win_index_for_root(&root) {
                    self.wins[i].dirty = true;
                }
            }
        }
    }
}

impl BufferHandler for State {
    fn buffer_destroyed(&mut self, _buffer: &wl_buffer::WlBuffer) {}
}

impl ShmHandler for State {
    fn shm_state(&self) -> &ShmState {
        &self.shm_state
    }
}

impl XdgShellHandler for State {
    fn xdg_shell_state(&mut self) -> &mut XdgShellState {
        &mut self.xdg_shell_state
    }

    fn new_toplevel(&mut self, surface: ToplevelSurface) {
        let id = self.next_id;
        self.next_id += 1;
        let size = self.logical_size(self.default_px);
        // Ein Android-Fenster pro Linux-Fenster: immer "maximiert", an allen Kanten anliegend.
        surface.with_pending_state(|s| {
            s.size = Some(size);
            s.states.set(xdg_toplevel::State::Maximized);
            s.states.set(xdg_toplevel::State::Activated);
            s.states.set(xdg_toplevel::State::TiledLeft);
            s.states.set(xdg_toplevel::State::TiledRight);
            s.states.set(xdg_toplevel::State::TiledTop);
            s.states.set(xdg_toplevel::State::TiledBottom);
        });
        self.wins.push(Win {
            id,
            window: Window::new_wayland_window(surface),
            target: None,
            px: self.default_px,
            dirty: true,
            title: String::new(),
            app_id: String::new(),
            announced: false,
        });
        // Android erst Bescheid geben, wenn der Client Titel/App-ID gesetzt hat (kommt vor dem ersten Commit);
        // spätestens beim nächsten Tick, siehe Compositor::announce.
    }

    fn new_popup(&mut self, surface: PopupSurface, positioner: PositionerState) {
        surface.with_pending_state(|s| s.geometry = positioner.get_geometry());
        let _ = self.popups.track_popup(PopupKind::Xdg(surface));
    }

    fn reposition_request(&mut self, surface: PopupSurface, positioner: PositionerState, token: u32) {
        surface.with_pending_state(|s| {
            s.geometry = positioner.get_geometry();
            s.positioner = positioner;
        });
        surface.send_repositioned(token);
    }

    fn grab(&mut self, _surface: PopupSurface, _seat: wl_seat::WlSeat, _serial: Serial) {}

    fn title_changed(&mut self, surface: ToplevelSurface) {
        self.update_meta(&surface);
    }

    fn app_id_changed(&mut self, surface: ToplevelSurface) {
        self.update_meta(&surface);
    }

    fn toplevel_destroyed(&mut self, surface: ToplevelSurface) {
        if let Some(i) = self.win_index_for_root(surface.wl_surface()) {
            let w = self.wins.remove(i);
            if w.announced {
                self.host.window_closed(w.id);
            }
        }
    }
}

impl State {
    fn update_meta(&mut self, surface: &ToplevelSurface) {
        let (title, app_id) = with_states(surface.wl_surface(), |states| {
            let d = states.data_map.get::<XdgToplevelSurfaceData>().unwrap().lock().unwrap();
            (
                d.title.clone().unwrap_or_default(),
                d.app_id.clone().unwrap_or_default(),
            )
        });
        if let Some(i) = self.win_index_for_root(surface.wl_surface()) {
            let w = &mut self.wins[i];
            if w.title != title || w.app_id != app_id {
                w.title = title;
                w.app_id = app_id;
                if w.announced {
                    self.host.window_changed(w.id, &w.title, &w.app_id);
                }
            }
        }
    }

    /// Meldet neue Fenster an Android, sobald sie ihren ersten Inhalt haben.
    pub fn announce(&mut self) {
        for w in &mut self.wins {
            if !w.announced
                && w.window.wl_surface().is_some_and(|s| {
                    with_states(&s, |st| {
                        st.data_map
                            .get::<RendererSurfaceStateUserData>()
                            .is_some_and(|d| d.lock().unwrap().buffer().is_some())
                    })
                })
            {
                w.announced = true;
                self.host.window_opened(w.id, &w.title, &w.app_id);
            }
        }
    }
}

impl XdgDecorationHandler for State {
    // Android zeichnet keine Titelleiste, also sagen wir "Server zeichnet" und zeichnen auch nichts:
    // Apps lassen dann ihre eigenen Leisten weg, wo sie das können.
    fn new_decoration(&mut self, toplevel: ToplevelSurface) {
        toplevel.with_pending_state(|s| s.decoration_mode = Some(DecorationMode::ServerSide));
    }

    fn request_mode(&mut self, toplevel: ToplevelSurface, _mode: DecorationMode) {
        toplevel.with_pending_state(|s| s.decoration_mode = Some(DecorationMode::ServerSide));
        if toplevel.is_initial_configure_sent() {
            toplevel.send_pending_configure();
        }
    }

    fn unset_mode(&mut self, toplevel: ToplevelSurface) {
        self.request_mode(toplevel, DecorationMode::ServerSide);
    }
}

impl SeatHandler for State {
    type KeyboardFocus = WlSurface;
    type PointerFocus = WlSurface;
    type TouchFocus = WlSurface;

    fn seat_state(&mut self) -> &mut SeatState<State> {
        &mut self.seat_state
    }

    fn cursor_image(&mut self, _seat: &Seat<Self>, _image: CursorImageStatus) {}

    fn focus_changed(&mut self, seat: &Seat<Self>, focused: Option<&WlSurface>) {
        let client = focused.and_then(|s| self.dh.get_client(s.id()).ok());
        set_data_device_focus(&self.dh, seat, client);
    }
}

impl SelectionHandler for State {
    type SelectionUserData = ();
}

impl DataDeviceHandler for State {
    fn data_device_state(&self) -> &DataDeviceState {
        &self.data_device_state
    }
}

impl ClientDndGrabHandler for State {}
impl ServerDndGrabHandler for State {}
impl OutputHandler for State {}

delegate_compositor!(State);
delegate_shm!(State);
delegate_xdg_shell!(State);
delegate_xdg_decoration!(State);
delegate_seat!(State);
delegate_data_device!(State);
delegate_output!(State);
delegate_viewporter!(State);
