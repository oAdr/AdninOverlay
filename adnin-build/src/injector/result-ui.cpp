#include "result-ui.h"
#include <commctrl.h>
#include <dwmapi.h>
#include <shlobj.h>
#include <algorithm>
#include <array>
#include <cmath>
#include <cwchar>
#include <cstring>
#include <iomanip>
#include <sstream>
#include <fstream>
#include <string_view>
#include <vector>

namespace adnin {
namespace {
constexpr COLORREF background_key = RGB(1, 1, 1);
constexpr COLORREF foreground = RGB(248, 250, 255);
constexpr COLORREF keyboard_cue = RGB(133, 211, 255);
constexpr wchar_t glass_backdrop_class[] = L"AdOverlayGlassBackdrop";
constexpr UINT_PTR animation_timer = 1;
constexpr UINT_PTR button_motion_timer = 2;
constexpr UINT_PTR hover_timer = 3;
constexpr int config_hint_id = 1004;
constexpr UINT animation_tick_ms = 16;
constexpr ULONGLONG fade_duration_ms = 200;
constexpr ULONGLONG success_hold_ms = 2000;
enum class Phase { appearing, visible, closing };

struct GlassPreferences {
  int transparency = 76;
  int blur = 35;
};

GlassPreferences glass_preferences() {
  GlassPreferences result;
  wchar_t directory[32768]{};
  const DWORD size = GetEnvironmentVariableW(L"LOCALAPPDATA", directory, 32768);
  if (!size || size >= 32768) return result;
  try {
    const auto path = std::filesystem::path(directory) / L"Adnin" / L"config.properties";
    if (!std::filesystem::is_regular_file(path) || std::filesystem::file_size(path) > 65536) return result;
    std::ifstream input(path, std::ios::binary);
    std::string line;
    while (std::getline(input, line)) {
      if (!line.empty() && line.back() == '\r') line.pop_back();
      const auto field = [&](std::string_view key, int& setting) {
        if (line.compare(0, key.size(), key) != 0) return;
        const auto value = std::string_view(line).substr(key.size());
        if (value.empty() || value.size() > 4 || value.find_first_not_of("0123456789") != std::string_view::npos) return;
        setting = std::clamp(std::stoi(std::string(value)), 0, 100);
      };
      field("ui.glassTransparencyPercent=", result.transparency);
      field("ui.glassBlurPercent=", result.blur);
    }
  } catch (...) { }
  return result;
}

// DWM's native desktop blur extends beyond custom window regions. Keep a
// downsampled in-memory backdrop for the blur layer instead. A fully transparent
// preference bypasses it; the notification otherwise keeps its opening snapshot.
struct DesktopBackdrop {
  HDC dc = nullptr;
  HBITMAP bitmap = nullptr;
  HGDIOBJ old_bitmap = nullptr;
  bool ready = false;
  const unsigned char* samples = nullptr;
  int stride = 0;

  ~DesktopBackdrop() {
    if (old_bitmap) SelectObject(dc, old_bitmap);
    if (bitmap) DeleteObject(bitmap);
    if (dc) DeleteDC(dc);
  }

  bool capture(HDC screen, RECT box, const GlassPreferences& preferences, bool adjustable = false) {
    if (!screen || (!adjustable && preferences.transparency == 100)) return false;
    const int width = box.right - box.left, height = box.bottom - box.top;
    if (width <= 0 || height <= 0) return false;
    const int scale = adjustable ? (std::max(width, height) + 479) / 480 : preferences.blur == 0 ? 1 : 2;
    const int radius = adjustable || preferences.blur == 0 ? 0 : 1 + preferences.blur * 12 / 100;
    const int pad = radius * 2;
    const int columns = (width + scale - 1) / scale + 2 * pad, rows = (height + scale - 1) / scale + 2 * pad;
    BITMAPINFO info{};
    info.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    info.bmiHeader.biWidth = columns;
    info.bmiHeader.biHeight = -rows;
    info.bmiHeader.biPlanes = 1;
    info.bmiHeader.biBitCount = 32;
    void* pixels = nullptr;
    dc = CreateCompatibleDC(screen);
    bitmap = CreateDIBSection(screen, &info, DIB_RGB_COLORS, &pixels, nullptr, 0);
    if (!dc || !bitmap || !pixels) return false;
    old_bitmap = SelectObject(dc, bitmap);
    SetStretchBltMode(dc, HALFTONE);
    SetBrushOrgEx(dc, 0, 0, nullptr);
    if (!StretchBlt(dc, 0, 0, columns, rows, screen, box.left - pad * scale, box.top - pad * scale,
        width + 2 * pad * scale, height + 2 * pad * scale, SRCCOPY)) return false;
    GdiFlush();
    auto* sample = static_cast<unsigned char*>(pixels);
    samples = sample;
    stride = columns * 4;
    source = {pad, pad, columns - pad, rows - pad};
    if (adjustable) return ready = true;
    std::vector<unsigned char> scratch(static_cast<size_t>(columns) * rows * 4);
    auto pass = [&](const unsigned char* src, unsigned char* dst, bool horizontal) {
      const int major = horizontal ? columns : rows, minor = horizontal ? rows : columns;
      const auto pixel = [&](int i, int j) { return (horizontal ? j * columns + i : i * columns + j) * 4; };
      for (int line = 0; line < minor; ++line) {
        for (int channel = 0; channel < 3; ++channel) {
          int sum = 0;
          for (int p = -radius; p <= radius; ++p) sum += src[pixel(std::clamp(p, 0, major - 1), line) + channel];
          for (int p = 0; p < major; ++p) {
            dst[pixel(p, line) + channel] = static_cast<unsigned char>(sum / (2 * radius + 1));
            sum += src[pixel(std::min(major - 1, p + radius + 1), line) + channel]
                 - src[pixel(std::max(0, p - radius), line) + channel];
          }
        }
      }
    };
    pass(sample, scratch.data(), true);
    pass(scratch.data(), sample, false);
    pass(sample, scratch.data(), true);
    pass(scratch.data(), sample, false);
    // Three separable box passes approximate a Gaussian without a browser surface.
    pass(sample, scratch.data(), true);
    pass(scratch.data(), sample, false);
    // No coloured wash. At full transparency the native backdrop is omitted entirely.
    for(int p=0;p<rows*columns*4;p+=4) {
      for(int c=0;c<3;++c) sample[p+c]=static_cast<unsigned char>(sample[p+c]*preferences.transparency/100);
    }
    return ready = true;
  }

  void draw(HDC target, RECT bounds) const {
    SetStretchBltMode(target, HALFTONE);
    SetBrushOrgEx(target, 0, 0, nullptr);
    StretchBlt(target, 0, 0, bounds.right, bounds.bottom, dc, source.left, source.top,
        source.right - source.left, source.bottom - source.top, SRCCOPY);
  }

  COLORREF pixel(int x, int y, int width, int height) const {
    const int column = source.left + std::clamp(x, 0, width - 1) * (source.right - source.left) / width;
    const int row = source.top + std::clamp(y, 0, height - 1) * (source.bottom - source.top) / height;
    const auto* value = samples + row * stride + column * 4;
    return RGB(value[2], value[1], value[0]);
  }


 private:
  RECT source{};
};

struct Spring {
  float position = 0, velocity = 0;
  void hover(float target, float elapsed) {
    constexpr double decay_rate = 17 * 0.42;
    const double frequency = 17 * std::sqrt(1 - 0.42 * 0.42);
    if (std::abs(position-target) < 0.005f && std::abs(velocity) < 0.02f) {
      position=target; velocity=0; return;
    }
    const double error=position-target, phase=(velocity+decay_rate*error)/frequency;
    const double decay=std::exp(-decay_rate*elapsed), sine=std::sin(frequency*elapsed), cosine=std::cos(frequency*elapsed);
    position=target+static_cast<float>(decay*(error*cosine+phase*sine));
    velocity=static_cast<float>(decay*(velocity*cosine-(error*frequency+decay_rate*phase)*sine));
  }
  void step(float target, float elapsed) {
    if (std::abs(position - target) < 0.01f && std::abs(velocity) < 0.08f) {
      position = target;
      velocity = 0;
      return;
    }
    // Subdivide late timer ticks so they do not add energy to the spring.
    while (elapsed > 0) {
      const float step = std::min(elapsed, 0.008f);
      velocity += ((target - position) * 620 - velocity * 35) * step;
      position += velocity * step;
      elapsed -= step;
    }
  }
};

// Read only the public language code from the unified user configuration.
int configured_language() {
  wchar_t directory[32768]{};
  const DWORD size = GetEnvironmentVariableW(L"LOCALAPPDATA", directory, 32768);
  if (!size || size >= 32768) return 0;
  try {
    const auto root = std::filesystem::path(directory) / L"Adnin";
    const auto config = root / L"config.properties";
    if (std::filesystem::exists(config)) {
      if (!std::filesystem::is_regular_file(config) || std::filesystem::file_size(config) > 65536) return 0;
      std::ifstream file(config, std::ios::binary);
      std::string line;
      while (std::getline(file, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.rfind("ui.language=", 0) == 0) {
          const auto value = line.substr(12);
          return value == "zh_CN" ? 1 : value == "zh_TW" ? 2 : 0;
        }
      }
      return 0;
    }
    // Read the pre-v23 language-only file once for migration compatibility.
    const auto legacy = root / L"language.txt";
    if (!std::filesystem::is_regular_file(legacy) || std::filesystem::file_size(legacy) > 16) return 0;
    std::ifstream file(legacy, std::ios::binary);
    std::string value; std::getline(file, value);
    return value == "zh_CN" ? 1 : value == "zh_TW" ? 2 : 0;
  } catch (...) { return 0; }
}

const wchar_t* translated(const wchar_t* en, const wchar_t* cn, const wchar_t* tw) {
  static const int language = configured_language();
  return language == 1 ? cn : language == 2 ? tw : en;
}

struct WindowState {
  const ResultReport& report;
  std::filesystem::path export_directory;
  HFONT title_font = nullptr;
  HFONT status_font = nullptr;
  HFONT button_font = nullptr;
  HFONT small_font = nullptr;
  int scale = 96;
  std::wstring feedback{};
  bool feedback_error = false;
  HWND countdown = nullptr;
  Phase phase = Phase::appearing;
  ULONGLONG phase_started = 0;
  BYTE alpha = 0;
  BYTE closing_alpha = 0;
  int countdown_seconds = 0;
  bool layered = true;
  bool keyboard_focus = false;
  HWND backdrop = nullptr;
  DesktopBackdrop desktop{};
  BYTE backdrop_opacity = 0;
  bool light_scene = false;
  COLORREF desktop_color = RGB(42, 42, 42);
  int panel_width = 1, panel_height = 1;
  HWND motion_button = nullptr;
  POINT drag_origin{};
  ULONGLONG button_tick = 0;
  float pull_x = 0, pull_y = 0;
  Spring button_x{}, button_y{}, button_press{};
  bool pointer_down = false;
  HWND hovered_button = nullptr;
  std::array<float, 2> hover_levels{};
  std::array<Spring, 2> hover_springs{};
  ULONGLONG hover_tick = 0;
  int px(int value) const { return MulDiv(value, scale, 96); }
  double dip(double value) const { return value * scale / 96.0; }
};

COLORREF primary_ink(const WindowState& state) { return state.light_scene ? RGB(10, 22, 50) : foreground; }
COLORREF muted_ink(const WindowState& state) { return state.light_scene ? RGB(25, 41, 66) : RGB(210, 225, 249); }

void focus_cues(WindowState& state, HWND window, bool keyboard);

LRESULT CALLBACK backdrop_proc(HWND window, UINT message, WPARAM wparam, LPARAM lparam) {
  if (message == WM_NCHITTEST) return HTTRANSPARENT;
  if (message == WM_MOUSEACTIVATE) return MA_NOACTIVATE;
  if (message == WM_ERASEBKGND) return 1;
  if (message == WM_PAINT) {
    RECT bounds{};
    GetClientRect(window, &bounds);
    PAINTSTRUCT paint{};
    const HDC dc = BeginPaint(window, &paint);
    const auto* desktop = reinterpret_cast<const DesktopBackdrop*>(GetWindowLongPtrW(window, GWLP_USERDATA));
    SetDCBrushColor(dc, RGB(36, 36, 36));
    FillRect(dc, &bounds, reinterpret_cast<HBRUSH>(GetStockObject(DC_BRUSH)));
    if (desktop && desktop->ready) desktop->draw(dc, bounds);
    EndPaint(window, &paint);
    return 0;
  }
  return DefWindowProcW(window, message, wparam, lparam);
}

void align_backdrop(WindowState& state, HWND window) {
  if (!state.backdrop) return;
  RECT bounds{};
  if (GetWindowRect(window, &bounds)) SetWindowPos(state.backdrop, window, bounds.left, bounds.top,
      bounds.right - bounds.left, bounds.bottom - bounds.top, SWP_NOACTIVATE | SWP_NOOWNERZORDER);
}

void move_button(WindowState& state, HWND owner) {
  if (!state.motion_button) return;
  const auto now = GetTickCount64();
  const float elapsed = static_cast<float>(std::min<ULONGLONG>(now - state.button_tick, 48)) * 0.001f;
  state.button_tick = now;
  state.button_x.step(state.pointer_down ? state.pull_x : 0, elapsed);
  state.button_y.step(state.pointer_down ? state.pull_y : 0, elapsed);
  state.button_press.step(state.pointer_down ? 1 : 0, elapsed);
  InvalidateRect(state.motion_button, nullptr, FALSE);
  if (!state.pointer_down && state.button_x.position == 0 && state.button_y.position == 0 && state.button_press.position == 0) {
    state.motion_button = nullptr;
    KillTimer(owner, button_motion_timer);
  }
}

void fade_hover(WindowState& state, HWND owner) {
  const auto now = GetTickCount64();
  const float elapsed = static_cast<float>(std::min<ULONGLONG>(now - state.hover_tick, 64)) * 0.001f;
  state.hover_tick = now;
  bool moving = false;
  constexpr std::array<int, 2> buttons{export_button_id, close_button_id};
  for (size_t i = 0; i < buttons.size(); ++i) {
    const HWND button = GetDlgItem(owner, buttons[i]);
    if (!button) continue;
    const float target = state.hovered_button == button ? 1.0f : 0.0f;
    auto& level = state.hover_levels[i];
    auto& spring=state.hover_springs[i];
    if (level == target && spring.velocity == 0) continue;
    spring.hover(target,elapsed);
    level=spring.position;
    moving |= level != target || spring.velocity != 0;
    InvalidateRect(button, nullptr, FALSE);
  }
  if (!moving) { KillTimer(owner, hover_timer); state.hover_tick = 0; }
}

LRESULT CALLBACK track_button(HWND button, UINT message, WPARAM wparam, LPARAM lparam,
                              UINT_PTR id, DWORD_PTR context) {
  auto& state = *reinterpret_cast<WindowState*>(context);
  const POINT point{static_cast<short>(LOWORD(lparam)), static_cast<short>(HIWORD(lparam))};
  const HWND owner = GetParent(button);
  if (message == WM_MOUSEMOVE || message == WM_MOUSELEAVE) {
    RECT bounds{};
    GetClientRect(button, &bounds);
    const bool inside = message == WM_MOUSEMOVE && PtInRect(&bounds, point);
    if (inside && state.hovered_button != button) {
      TRACKMOUSEEVENT track{sizeof(track), TME_LEAVE, button, 0};
      TrackMouseEvent(&track);
      state.hovered_button = button;
    } else if (!inside && state.hovered_button == button) state.hovered_button = nullptr;
    else goto pointer_motion;
    if (!state.hover_tick) state.hover_tick = GetTickCount64();
    SetTimer(owner, hover_timer, animation_tick_ms, nullptr);
  }
pointer_motion:
  if (message == WM_LBUTTONDOWN && state.phase != Phase::closing) {
    focus_cues(state, GetParent(button), false);
    if (state.motion_button != button) {
      if (state.motion_button) InvalidateRect(state.motion_button, nullptr, FALSE);
      state.button_x = {}; state.button_y = {}; state.button_press = {};
    }
    state.motion_button = button;
    state.drag_origin = point;
    state.pull_x = state.pull_y = 0;
    state.pointer_down = true;
    state.button_tick = GetTickCount64();
    SetTimer(GetParent(button), button_motion_timer, animation_tick_ms, nullptr);
  } else if (state.motion_button == button && message == WM_MOUSEMOVE && state.pointer_down) {
    const bool close = GetDlgCtrlID(button) == close_button_id;
    const auto offset = [&](float value, int distance) {
      return value * state.px(distance) / std::hypot(value, static_cast<float>(state.px(close ? 10 : 14)));
    };
    state.pull_x = offset(static_cast<float>(point.x - state.drag_origin.x), close ? 7 : 14);
    state.pull_y = offset(static_cast<float>(point.y - state.drag_origin.y), close ? 7 : 10);
  } else if (state.motion_button == button && (message == WM_LBUTTONUP || message == WM_CAPTURECHANGED || message == WM_CANCELMODE)) {
    state.pointer_down = false;
  }
  if (message == WM_NCDESTROY) RemoveWindowSubclass(button, track_button, id);
  return DefSubclassProc(button, message, wparam, lparam);
}

int CALLBACK found_font(const LOGFONTW*, const TEXTMETRICW*, DWORD, LPARAM found) {
  *reinterpret_cast<bool*>(found) = true;
  return 0;
}

const wchar_t* font_face(HDC screen, const wchar_t* preferred) {
  if (screen) {
    LOGFONTW query{};
    query.lfCharSet = DEFAULT_CHARSET;
    std::wcsncpy(query.lfFaceName, preferred, LF_FACESIZE - 1);
    bool found = false;
    EnumFontFamiliesExW(screen, &query, found_font, reinterpret_cast<LPARAM>(&found), 0);
    if (found) return preferred;
  }
  return L"Segoe UI";
}

HFONT ui_font(const WindowState& state, int size, int weight, const wchar_t* face) {
  HFONT font = CreateFontW(-state.px(size), 0, 0, 0, weight, FALSE, FALSE, FALSE,
                          DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS,
                          ANTIALIASED_QUALITY, DEFAULT_PITCH, face);
  if (!font)
    font = CreateFontW(-state.px(size), 0, 0, 0, weight, FALSE, FALSE, FALSE,
                        DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS,
                        ANTIALIASED_QUALITY, DEFAULT_PITCH, L"Segoe UI");
  return font;
}

void focus_cues(WindowState& state, HWND window, bool keyboard) {
  if (state.keyboard_focus == keyboard) return;
  state.keyboard_focus = keyboard;
  SendMessageW(window, WM_CHANGEUISTATE,
                MAKEWPARAM(keyboard ? UIS_CLEAR : UIS_SET, UISF_HIDEFOCUS), 0);
  if (const HWND close = GetDlgItem(window, close_button_id)) InvalidateRect(close, nullptr, FALSE);
  if (const HWND export_control = GetDlgItem(window, export_button_id)) InvalidateRect(export_control, nullptr, FALSE);
}

void opacity(WindowState& state, HWND window, BYTE value) {
  state.alpha = value;
  if (state.layered && !SetLayeredWindowAttributes(window, background_key, value, LWA_ALPHA | LWA_COLORKEY)) {
    // A failed animation setup must never leave an invisible, unclosable window.
    SetWindowLongPtrW(window, GWL_EXSTYLE, GetWindowLongPtrW(window, GWL_EXSTYLE) & ~WS_EX_LAYERED);
    state.layered = false;
    state.alpha = 255;
  }
  if (state.backdrop) {
    const BYTE tint = static_cast<BYTE>(value * state.backdrop_opacity / 255);
    SetLayeredWindowAttributes(state.backdrop, 0, tint, LWA_ALPHA);
    if (tint != 0 && !IsWindowVisible(state.backdrop)) {
      ShowWindow(state.backdrop, SW_SHOWNOACTIVATE);
    } else if (tint == 0 && IsWindowVisible(state.backdrop)) {
      ShowWindow(state.backdrop, SW_HIDE);
    }
  }
}

void countdown(WindowState& state, int seconds) {
  if (!state.countdown || state.countdown_seconds == seconds) return;
  state.countdown_seconds = seconds;
  const std::wstring label = seconds > 0 ? std::wstring(translated(L"Closing in ",L"",L""))
      + std::to_wstring(seconds) + translated(L"s",L" 秒后关闭",L" 秒後關閉") : L"";
  SetWindowTextW(state.countdown, label.c_str());
}

void begin_close(WindowState& state, HWND window) {
  if (state.phase == Phase::closing) return;
  state.phase = Phase::closing;
  state.phase_started = GetTickCount64();
  state.closing_alpha = state.alpha;
  countdown(state, 0);
  EnableWindow(GetDlgItem(window, close_button_id), FALSE);
  if (const HWND button = GetDlgItem(window, export_button_id)) EnableWindow(button, FALSE);
  if (!state.layered || !state.alpha || !SetTimer(window, animation_timer, animation_tick_ms, nullptr))
    DestroyWindow(window);
}

void animate(WindowState& state, HWND window) {
  const ULONGLONG now = GetTickCount64();
  const ULONGLONG elapsed = now - state.phase_started;
  if (state.phase == Phase::appearing) {
    const ULONGLONG progress = std::min(elapsed, fade_duration_ms);
    if (progress < fade_duration_ms)
      opacity(state, window, static_cast<BYTE>(progress * 255 / fade_duration_ms));
    if (progress == fade_duration_ms || !state.layered) {
      state.phase = Phase::visible;
      state.phase_started = now;
      if (state.report.status == 0) countdown(state, 2);
      else KillTimer(window, animation_timer);
      // Publish the fully visible state after its countdown label is ready.
      opacity(state, window, 255);
    }
  } else if (state.phase == Phase::visible) {
    if (state.report.status == 0) {
      if (elapsed >= success_hold_ms) begin_close(state, window);
      else countdown(state, static_cast<int>((success_hold_ms - elapsed + 999) / 1000));
    }
  } else {
    const ULONGLONG remaining = fade_duration_ms - std::min(elapsed, fade_duration_ms);
    opacity(state, window, static_cast<BYTE>(remaining * state.closing_alpha / fade_duration_ms));
    if (!remaining || !state.layered) DestroyWindow(window);
  }
}

std::string stamp(const SYSTEMTIME& value) {
  std::ostringstream text;
  text << std::setfill('0') << std::setw(4) << value.wYear << '-'
       << std::setw(2) << value.wMonth << '-' << std::setw(2) << value.wDay << 'T'
       << std::setw(2) << value.wHour << ':' << std::setw(2) << value.wMinute << ':'
       << std::setw(2) << value.wSecond << 'Z';
  return text.str();
}

bool export_log(const ResultReport& report, std::filesystem::path directory) {
  if (directory.empty()) {
    PWSTR desktop = nullptr;
    const HRESULT result = SHGetKnownFolderPath(FOLDERID_Desktop, KF_FLAG_DEFAULT, nullptr, &desktop);
    if (FAILED(result) || !desktop) return false;
    directory = desktop;
    CoTaskMemFree(desktop);
  }
  SYSTEMTIME now{};
  GetSystemTime(&now);
  std::wostringstream name;
  name << L"Adnin-injection-failed-" << std::setfill(L'0') << std::setw(4) << now.wYear
       << std::setw(2) << now.wMonth << std::setw(2) << now.wDay << L'-'
       << std::setw(2) << now.wHour << std::setw(2) << now.wMinute << std::setw(2) << now.wSecond
       << L'-' << GetCurrentProcessId();
  const std::string contents = diagnostic_text(report);
  for (unsigned sequence = 0; sequence < 32; ++sequence) {
    const auto path = directory / (name.str() + (sequence ? L"-" + std::to_wstring(sequence) : L"") + L".log");
    HANDLE file = CreateFileW(path.c_str(), GENERIC_WRITE, 0, nullptr, CREATE_NEW, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (file == INVALID_HANDLE_VALUE) {
      if (GetLastError() == ERROR_FILE_EXISTS || GetLastError() == ERROR_ALREADY_EXISTS) continue;
      return false;
    }
    DWORD written = 0;
    const bool ok = WriteFile(file, contents.data(), static_cast<DWORD>(contents.size()), &written, nullptr)
                    && written == contents.size() && FlushFileBuffers(file);
    CloseHandle(file);
    if (!ok) DeleteFileW(path.c_str());
    return ok;
  }
  return false;
}

void text(HDC dc, HFONT font, COLORREF color, const wchar_t* value, RECT box, UINT flags) {
  HGDIOBJ old = SelectObject(dc, font);
  SetBkMode(dc, TRANSPARENT);
  SetTextColor(dc, color);
  DrawTextW(dc, value, -1, &box, flags);
  SelectObject(dc, old);
}

struct GlassBounds { double left, top, right, bottom; };
struct GlassPoint { double x, y; };
constexpr int panel_corner_dip = 24;
constexpr int close_button_size_dip = 34;
constexpr int close_button_inset_dip = 28;
constexpr size_t corner_segments = 24;
using GlassOutline = std::array<GlassPoint, 4 * (corner_segments + 1)>;

GlassOutline smooth_corners(GlassBounds bounds, double radius) {
  // A cubic superellipse meets each straight edge with zero curvature. Every
  // corner includes both tangent points so the four straight links stay flat.
  constexpr double exponent = 3.0;
  const double x_radius = std::clamp(radius, 0.0, (bounds.right - bounds.left) / 2);
  const double y_radius = std::clamp(radius, 0.0, (bounds.bottom - bounds.top) / 2);
  GlassOutline points{};
  for (size_t i = 0; i <= corner_segments; ++i) {
    const double t = static_cast<double>(i) / corner_segments;
    const double length = std::pow(std::pow(t, exponent) + std::pow(1 - t, exponent), -1 / exponent);
    const double a = t * length, b = (1 - t) * length;
    points[i] = {bounds.left + (1 - b) * x_radius, bounds.top + (1 - a) * y_radius};
    points[corner_segments + 1 + i] = {bounds.right - (1 - a) * x_radius, bounds.top + (1 - b) * y_radius};
    points[2 * (corner_segments + 1) + i] = {bounds.right - (1 - b) * x_radius, bounds.bottom - (1 - a) * y_radius};
    points[3 * (corner_segments + 1) + i] = {bounds.left + (1 - a) * x_radius, bounds.bottom - (1 - b) * y_radius};
  }
  return points;
}

HRGN glass_window_region(const GlassOutline& shape) {
  std::array<POINT, GlassOutline{}.size()> region{};
  for (size_t i = 0; i < shape.size(); ++i) region[i] = {std::lround(shape[i].x), std::lround(shape[i].y)};
  return CreatePolygonRgn(region.data(), static_cast<int>(region.size()), WINDING);
}

void clip_glass_window(HWND window, const GlassOutline& shape) {
  if (HRGN clipping = glass_window_region(shape); clipping && !SetWindowRgn(window, clipping, FALSE)) DeleteObject(clipping);
}


COLORREF mix_pixel(COLORREF from, COLORREF to, double coverage) {
  const auto channel = [coverage](int a, int b) { return std::lround(a + (b - a) * coverage); };
  return RGB(channel(GetRValue(from), GetRValue(to)), channel(GetGValue(from), GetGValue(to)),
      channel(GetBValue(from), GetBValue(to)));
}

// The foreground window is color-keyed for native child controls and fades.
// Compute fractional coverage at device-pixel centers and blend only its drawn
// pixels over the matching desktop estimate. Entirely empty pixels keep the key.
class GlassRaster {
 public:
  GlassRaster(const WindowState& state, RECT bounds, POINT origin = {})
      : state(state), bounds(bounds), origin(origin), width(bounds.right - bounds.left), height(bounds.bottom - bounds.top) {}

  void clear() {
    const auto background = state.layered ? background_key : RGB(42, 42, 42);
    pixels.assign(static_cast<size_t>(width) * height, dib_color(background));
  }

  void present(HDC dc) const {
    if (pixels.empty()) return;
    BITMAPINFO info{};
    info.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    info.bmiHeader.biWidth = width;
    info.bmiHeader.biHeight = -height;
    info.bmiHeader.biPlanes = 1;
    info.bmiHeader.biBitCount = 32;
    SetDIBitsToDevice(dc, bounds.left, bounds.top, width, height, 0, 0, 0, height,
        pixels.data(), &info, DIB_RGB_COLORS);
  }

  void circle(double cx, double cy, double radius, double stroke, COLORREF color) {
    const double padding = stroke * 0.5 + 1;
    each({cx - radius - padding, cy - radius - padding, cx + radius + padding, cy + radius + padding},
        [&](int x, int y) {
          const double distance = std::hypot(x + 0.5 - cx, y + 0.5 - cy) - radius;
          const double coverage = stroke == 0 ? 0.5 - distance : 0.5 + stroke / 2 - std::abs(distance);
          blend(x, y, color, coverage);
        });
  }

  void stroke(const GlassPoint* points, size_t count, double stroke_width, COLORREF color, bool closed = false) {
    if (coverage.size() != pixels.size()) coverage.resize(pixels.size());
    std::fill(coverage.begin(), coverage.end(), 0);
    const double radius = stroke_width / 2 + 0.5;
    for (size_t i = 0; i < count - (closed ? 0 : 1); ++i) {
      const auto a = points[i], b = points[(i + 1) % count];
      const double dx = b.x - a.x, dy = b.y - a.y;
      const double length = std::max(1e-9, dx * dx + dy * dy);
      each({std::min(a.x, b.x)-radius, std::min(a.y, b.y)-radius,
          std::max(a.x, b.x)+radius, std::max(a.y, b.y)+radius}, [&](int x, int y) {
        const double px = x + 0.5 - a.x, py = y + 0.5 - a.y;
        const double t = std::clamp((px * dx + py * dy) / length, 0.0, 1.0);
        const double weight = radius - std::hypot(px - t * dx, py - t * dy);
        auto& value = coverage[index(x, y)];
        if (weight > 0) value = std::max(value, static_cast<BYTE>(std::lround(std::min(1.0, weight) * 255)));
      });
    }
    for (int y = bounds.top; y < bounds.bottom; ++y) for (int x = bounds.left; x < bounds.right; ++x)
      blend(x, y, color, coverage[index(x, y)] / 255.0);
  }

  void medallion(double cx, double cy, double radius, COLORREF accent) {
    if(state.layered && state.backdrop_opacity==0) return;
    const double pad = radius*1.4;
    each({cx-pad,cy-pad,cx+pad,cy+pad},[&](int x,int y){
      const double dx=(x+0.5-cx)/radius, dy=(y+0.5-cy)/radius;
      const double r=std::hypot(dx,dy);
      if(r>1) {
        const double halo = 1-std::clamp((r-1)/0.35,0.0,1.0);
        blend(x,y,accent,0.10*halo*halo);
      } else {
        const double glint = std::max(0.0,-0.6*dx-0.8*dy);
        blend(x,y,state.light_scene ? RGB(245,252,255) : RGB(12,12,12),0.48);
        blend(x,y,accent,0.09+0.18*r*r*r+glint*0.18);
      }
    });
  }

  void action(GlassBounds face, float press, float hover, bool focused) {
    const double h=face.bottom-face.top,r=h/2;
    const double apart=1-std::clamp(static_cast<double>(press),0.0,1.0);
    const double body_right=face.right-h*1.25*apart;
    const double cx=(face.left+body_right)/2,cy=(face.top+face.bottom)/2;
    const double drop_x=face.right-r;
    const double softness=std::max(0.001,h*0.34*std::sin(3.141592653589793*apart));
    each({face.left-4,face.top-4,face.right+4,face.bottom+5},[&](int x,int y){
      const double px=x+0.5,py=y+0.5;
      const double dx=std::max(std::abs(px-cx)-std::max(0.0,(body_right-face.left)/2-r),0.0);
      const double a=std::hypot(dx,py-cy)-r,b=std::hypot(px-drop_x,py-cy)-r;
      const double k=std::max(softness-std::abs(a-b),0.0)/softness;
      const double d=std::min(a,b)-k*k*softness*0.25;
      if(d>0){blend(x,y,RGB(0,0,0),0.16*(1-std::clamp(d/4,0.0,1.0)));return;}
      // The owner-drawn popup uses the same union normal and v3.4 bevel in DIPs.
      const double pc=1-apart, unit=h/120, bevel=(50.4+11.6*pc)*unit;
      const double ramp=std::pow(std::clamp(-d/bevel,0.0,1.0),1.0/1.4);
      const double depth=1-std::sqrt(ramp*(2-ramp));
      const double share=0.5*std::clamp(1+(a-b)/softness,0.0,2.0);
      const double body_nx=std::copysign(dx,px-cx)/std::max(0.001,a+r);
      double nx=body_nx*(1-share)+(px-drop_x)/std::max(0.001,b+r)*share;
      double ny=(py-cy)*((1-share)/std::max(0.001,a+r)+share/std::max(0.001,b+r));
      const double inverse=1/std::max(0.001,std::hypot(nx,ny));
      nx*=inverse;ny*=inverse;
      const double up=std::max(-ny,0.0), down=std::max(ny,0.0);
      const double left=std::max(-nx,0.0),right=std::max(nx,0.0);
      const auto smooth=[](double x){x=std::clamp(x,0.0,1.0);return x*x*(3-2*x);};
      COLORREF base=RGB(10,108,255);
      if(state.desktop.ready && -d<bevel*0.35){
        const double bend=unit*(44-7*pc)*std::pow(1-smooth(-d/(bevel*0.35)),1.6);
        const auto scene=state.desktop.pixel(origin.x+x-std::lround(nx*bend),origin.y+y-std::lround(ny*bend),state.panel_width,state.panel_height);
        base=mix_pixel(base,scene,0.2*std::pow(depth,1.6));
      }
      const double inset=std::exp(-std::pow((d/bevel+0.45)/0.26,2.0));
      const double shade=0.09*smooth(0.5+2*(cy-py)/h)+0.07*inset*(0.9*right+0.5*up+0.4*left+0.3*down);
      base=mix_pixel(base,RGB(0,0,0),shade);
      const double rw=std::max(1.1,unit);
      const double line=1-smooth(std::abs(d+1.8*rw)/(1.6*rw));
      const double spec=0.9*right*right*std::exp(-std::pow((py-cy)/(30*unit),2.0))+0.2*down*down+0.55*left*left;
      const double light=0.55*line*spec+0.08*down*smooth((depth-0.72)/0.26)+0.06*hover+0.10*pc;
      base=mix_pixel(base,focused?keyboard_cue:RGB(212,235,255),light+(focused?0.26*line:0));
      blend(x,y,base,0.5-d);
    });
  }

 private:
  const WindowState& state;
  RECT bounds;
  POINT origin;
  int width, height;
  std::vector<DWORD> pixels;
  std::vector<BYTE> coverage;

  static DWORD dib_color(COLORREF color) { return RGB(GetBValue(color), GetGValue(color), GetRValue(color)); }
  size_t index(int x, int y) const { return (y - bounds.top) * static_cast<size_t>(width) + x - bounds.left; }

  template <typename Draw>
  void each(GlassBounds area, Draw draw) {
    const int top = std::max<int>(bounds.top, static_cast<int>(std::floor(area.top)));
    const int bottom = std::min<int>(bounds.bottom, static_cast<int>(std::ceil(area.bottom)));
    const int left = std::max<int>(bounds.left, static_cast<int>(std::floor(area.left)));
    const int right = std::min<int>(bounds.right, static_cast<int>(std::ceil(area.right)));
    for (int y = top; y < bottom; ++y) for (int x = left; x < right; ++x) draw(x, y);
  }

  void blend(int x, int y, COLORREF ink, double weight) {
    if (weight <= 0) return;
    auto& value = pixels[index(x, y)];
    COLORREF under = dib_color(value);
    if (under == background_key) {
      if (state.layered && state.backdrop_opacity==0) {
        // A colour-key window cannot blend a half-alpha fringe against unknown pixels.
        if(weight>=0.5)value=dib_color(ink);
        return;
      }
      const COLORREF glass = state.desktop.ready ? state.desktop.pixel(x + origin.x, y + origin.y,
          state.panel_width, state.panel_height) : RGB(36, 36, 36);
      under = mix_pixel(state.desktop_color, glass, state.backdrop_opacity / 255.0);
    }
    value = dib_color(mix_pixel(under, ink, std::min(1.0, weight)));
  }
};

void paint(WindowState& state, HWND window, HDC dc) {
  RECT client{};
  GetClientRect(window, &client);
  const bool success = state.report.status == 0;
  const double cx = client.right / 2.0;
  const double cy = state.dip(success ? 97 : 82);
  const COLORREF accent = success ? (state.light_scene ? RGB(4, 106, 68) : RGB(85, 242, 167)) : state.light_scene ? RGB(162, 29, 54) : RGB(255, 137, 149);
  GlassRaster raster(state, client);
  raster.clear();
  const double rim = state.dip(0.8);
  const auto outline_shape = smooth_corners({rim, rim, client.right - rim, client.bottom - rim},
      state.dip(panel_corner_dip) - rim);
  raster.stroke(outline_shape.data(), outline_shape.size(), state.dip(0.7),
      state.light_scene ? RGB(162, 186, 218) : RGB(132, 132, 136), true);
  const size_t first_glint = corner_segments / 2;
  const size_t glint_count = corner_segments + 2;
  raster.stroke(outline_shape.data() + first_glint, glint_count, state.dip(0.6),
      state.light_scene ? RGB(238, 249, 255) : RGB(204, 204, 209));
  raster.medallion(cx,cy,state.dip(25),accent);
  raster.circle(cx, cy, state.dip(25), state.dip(0.85), accent);
  if (success) {
    GlassPoint check[]{{cx - state.dip(10), cy}, {cx - state.dip(3), cy + state.dip(7)},
                       {cx + state.dip(11), cy - state.dip(8)}};
    raster.stroke(check, std::size(check), state.dip(3), accent);
  } else {
    const double arm = state.dip(7);
    GlassPoint down[]{{cx - arm, cy - arm}, {cx + arm, cy + arm}};
    GlassPoint up[]{{cx + arm, cy - arm}, {cx - arm, cy + arm}};
    raster.stroke(down, std::size(down), state.dip(3), accent);
    raster.stroke(up, std::size(up), state.dip(3), accent);
  }
  raster.present(dc);
  RECT label{0, state.px(success ? 137 : 122), client.right, state.px(success ? 193 : 178)};
  text(dc, state.status_font, success ? primary_ink(state) : accent,
       success ? translated(L"success",L"成功",L"成功") : translated(L"failed",L"失败",L"失敗"), label,
       DT_CENTER | DT_SINGLELINE | DT_VCENTER | DT_NOPREFIX);
  RECT title{state.px(28),state.px(18),client.right-state.px(65),state.px(44)};
  text(dc,state.title_font,primary_ink(state),L"AdOverlay v26",title,DT_LEFT|DT_SINGLELINE|DT_VCENTER|DT_NOPREFIX);
  if (state.report.preview) {
    RECT preview{state.px(180),state.px(24),state.px(300),state.px(42)};
    text(dc,state.small_font,muted_ink(state),L"preview",preview,DT_LEFT|DT_SINGLELINE|DT_NOPREFIX);
  }
  if (!state.feedback.empty()) {
    RECT feedback{state.px(20), state.px(235), client.right - state.px(20), state.px(266)};
    text(dc, state.small_font, state.feedback_error ? accent : muted_ink(state), state.feedback.c_str(), feedback,
         DT_CENTER | DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS | DT_NOPREFIX);
  }
}

void draw_button(WindowState& state, const DRAWITEMSTRUCT& item) {
  const bool close = item.CtlID == close_button_id;
  const bool pressed = (item.itemState & ODS_SELECTED) != 0;
  const bool focused = state.keyboard_focus && (item.itemState & (ODS_FOCUS | ODS_NOFOCUSRECT)) == ODS_FOCUS;
  const float hover = state.hover_levels[close ? 1 : 0];
  const bool moving = state.motion_button == item.hwndItem;
  const float pull_x = moving ? state.button_x.position : 0, pull_y = moving ? state.button_y.position : 0;
  const float compression = moving ? state.button_press.position : 0;
  POINT origin{};
  MapWindowPoints(item.hwndItem, GetParent(item.hwndItem), &origin, 1);
  GlassRaster raster(state, item.rcItem, origin);
  raster.clear();
  if (close) {
    const int lift = std::lround(std::clamp(hover,0.0f,1.0f) * 25);
    const double center_x = (item.rcItem.left + item.rcItem.right) / 2.0;
    const double center_y = (item.rcItem.top + item.rcItem.bottom) / 2.0;
    const double cx = center_x, cy = center_y;
    const double radius_change = state.dip(10) * (0.16 * hover + 0.08 * compression);
    const double available = std::min({cx - item.rcItem.left, item.rcItem.right - cx,
                                        cy - item.rcItem.top, item.rcItem.bottom - cy}) - 0.75;
    const double radius = std::max(1.0, std::min(available, state.dip(10) + radius_change));
    raster.circle(cx, cy, radius, 0, pressed ? RGB(221, 62, 54) : RGB(255, 95 + lift, 86 + lift));
    raster.circle(cx, cy, radius-state.dip(0.65), state.dip(0.7), RGB(255, 174, 166));
    const double arm=radius*0.31;
    GlassPoint forward[]{{cx-arm,cy-arm},{cx+arm,cy+arm}};
    GlassPoint reverse[]{{cx+arm,cy-arm},{cx-arm,cy+arm}};
    raster.stroke(forward,2,state.dip(1.15),RGB(100,12,8));
    raster.stroke(reverse,2,state.dip(1.15),RGB(100,12,8));
    if (focused) raster.circle(center_x, center_y, state.dip(14), state.dip(1.25), keyboard_cue);
    raster.present(item.hDC);
  } else {
    const double grow=1+0.04*hover+0.045*compression;
    const double w=state.dip(158)*grow,h=state.dip(32)*grow;
    const double cx=(item.rcItem.left+item.rcItem.right)/2.0+pull_x,cy=(item.rcItem.top+item.rcItem.bottom)/2.0+pull_y;
    const GlassBounds face{cx-w/2,cy-h/2,cx+w/2,cy+h/2};
    raster.action(face,compression,hover,focused);
    const double drop_x=face.right-h/2;
    const double arm=state.dip(3.5);
    GlassPoint shaft[]{{drop_x-arm,cy},{drop_x+arm,cy}};
    GlassPoint arrow[]{{drop_x,cy-arm},{drop_x+arm,cy},{drop_x,cy+arm}};
    raster.stroke(shaft,std::size(shaft),state.dip(1),foreground);
    raster.stroke(arrow,std::size(arrow),state.dip(1),foreground);
    raster.present(item.hDC);
    const RECT label{std::lround(face.left),std::lround(face.top),std::lround(face.right-h*1.25),std::lround(face.bottom)};
    text(item.hDC,state.button_font,foreground,translated(L"Export log",L"导出日志",L"匯出紀錄"),label,
         DT_CENTER|DT_VCENTER|DT_SINGLELINE|DT_NOPREFIX);
  }
}

LRESULT CALLBACK result_proc(HWND window, UINT message, WPARAM wparam, LPARAM lparam) {
  auto* state = reinterpret_cast<WindowState*>(GetWindowLongPtrW(window, GWLP_USERDATA));
  if (message == WM_NCCREATE) {
    state = static_cast<WindowState*>(reinterpret_cast<CREATESTRUCTW*>(lparam)->lpCreateParams);
    SetWindowLongPtrW(window, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(state));
  }
  if (!state) return DefWindowProcW(window, message, wparam, lparam);
  switch (message) {
    case WM_NEXTDLGCTL: {
      // IsDialogMessage sends this to a normal custom window too, but
      // DefWindowProc does not implement DefDlgProc's focus traversal.
      const HWND current = GetFocus();
      const HWND next = lparam ? reinterpret_cast<HWND>(wparam)
          : GetNextDlgTabItem(window, IsChild(window, current) ? current : nullptr, wparam != 0);
      if (next && IsChild(window, next) && IsWindowEnabled(next)) SetFocus(next);
      return 0;
    }
    case WM_PAINT: {
      PAINTSTRUCT paint_state{};
      HDC dc = BeginPaint(window, &paint_state);
      paint(*state, window, dc);
      EndPaint(window, &paint_state);
      return 0;
    }
    case WM_PRINTCLIENT:
      paint(*state, window, reinterpret_cast<HDC>(wparam));
      return 0;
    case WM_ERASEBKGND: return 1;
    case WM_DRAWITEM:
      draw_button(*state, *reinterpret_cast<DRAWITEMSTRUCT*>(lparam));
      return TRUE;
    case WM_CTLCOLORSTATIC: {
      const HDC dc = reinterpret_cast<HDC>(wparam);
      SetTextColor(dc, muted_ink(*state));
      SetBkColor(dc, state->layered ? background_key : RGB(42, 42, 42));
      SetDCBrushColor(dc, state->layered ? background_key : RGB(42, 42, 42));
      return reinterpret_cast<LRESULT>(GetStockObject(DC_BRUSH));
    }
    case WM_TIMER:
      if (wparam == animation_timer) animate(*state, window);
      if (wparam == button_motion_timer) move_button(*state, window);
      if (wparam == hover_timer) fade_hover(*state, window);
      return 0;
    case WM_MOVE:
      align_backdrop(*state, window);
      return 0;
    case WM_NCHITTEST: {
      POINT point{static_cast<short>(LOWORD(lparam)), static_cast<short>(HIWORD(lparam))};
      ScreenToClient(window, &point);
      RECT area{};
      GetClientRect(window, &area);
      if (point.y < state->px(42) && point.x < area.right - state->px(48)) return HTCAPTION;
      return HTCLIENT;
    }
    case WM_COMMAND:
      if (state->phase == Phase::closing || HIWORD(wparam) != BN_CLICKED) return 0;
      if (LOWORD(wparam) == close_button_id) {
        begin_close(*state, window);
      } else if (LOWORD(wparam) == export_button_id && state->report.status != 0) {
        bool ok = false;
        try { ok = export_log(state->report, state->export_directory); } catch (...) { ok = false; }
        state->feedback = ok ? (state->export_directory.empty()
                             ? translated(L"Log saved to Desktop",L"日志已保存到桌面",L"紀錄已儲存至桌面")
                             : translated(L"Log exported",L"日志已导出",L"紀錄已匯出"))
                             : translated(L"Export failed. Try again.",L"导出失败，请重试。",L"匯出失敗，請重試。");
        state->feedback_error = !ok;
        InvalidateRect(window, nullptr, FALSE);
      }
      return 0;
    case WM_SYSCOMMAND:
      if ((wparam & 0xfff0) == SC_CLOSE) { begin_close(*state, window); return 0; }
      return DefWindowProcW(window, message, wparam, lparam);
    case WM_CLOSE: begin_close(*state, window); return 0;
    case WM_DESTROY:
      KillTimer(window, animation_timer);
      KillTimer(window, button_motion_timer);
      KillTimer(window, hover_timer);
      PostQuitMessage(0);
      return 0;
    default: return DefWindowProcW(window, message, wparam, lparam);
  }
}
}  // namespace

std::string diagnostic_text(const ResultReport& report) {
  std::ostringstream log;
  log << "Adnin injector diagnostic\nScope: this attempt only\n"
      << "Started UTC: " << stamp(report.started_utc) << '\n'
      << "Preview: " << (report.preview ? "yes (no injection performed)" : "no") << '\n'
      << "Result: " << (report.status == 0 ? "success" : "failed") << '\n'
      << "Exit code: " << report.status << "\nWin32 error: " << report.system_error << '\n'
      << "Elapsed milliseconds: " << report.elapsed_ms << '\n';
  if (report.target_pid) log << "Target PID: " << *report.target_pid << '\n';
  if (report.timeout_ms) log << "Timeout milliseconds: " << report.timeout_ms << '\n';
  if (!report.selected_client.empty()) log << "Client: " << report.selected_client << '\n';
  if (!report.runtime_profile.empty()) log << "Runtime profile: " << report.runtime_profile << '\n';
  if (!report.selected_client.empty()) log << "Title version: "
      << (report.title_version_confirmed ? "1.8.9" : "unspecified; runtime checks required") << '\n';
  if (!report.failure.empty()) log << "Diagnostic: " << report.failure << '\n';
  if (report.runtime_checked)
    log << "Runtime flags: classes=" << report.runtime_classes << " pump="
        << (report.runtime_pump_required ? (report.runtime_pump ? "1" : "0") : "not required")
        << " hooks=" << report.runtime_hooks << " heartbeat=" << report.runtime_heartbeat << '\n';
  log << "Steps:\n";
  for (const auto& event : report.events) log << "- " << event << '\n';
  log << "No API keys, URLs, configuration, chat, process command lines or file paths were collected.\n";
  return log.str();
}

bool show_result_window(const ResultReport& report, const std::filesystem::path& export_directory) {
  SetProcessDPIAware();
  HINSTANCE instance = GetModuleHandleW(nullptr);
  WNDCLASSEXW cls{};
  cls.cbSize = sizeof(cls);
  cls.lpfnWndProc = result_proc;
  cls.hInstance = instance;
  cls.hCursor = LoadCursorW(nullptr, IDC_ARROW);
  cls.hIcon = static_cast<HICON>(LoadImageW(instance, MAKEINTRESOURCEW(201), IMAGE_ICON,
                                           GetSystemMetrics(SM_CXICON), GetSystemMetrics(SM_CYICON), LR_SHARED));
  cls.hIconSm = static_cast<HICON>(LoadImageW(instance, MAKEINTRESOURCEW(201), IMAGE_ICON,
                                             GetSystemMetrics(SM_CXSMICON), GetSystemMetrics(SM_CYSMICON), LR_SHARED));
  cls.lpszClassName = result_window_class;
  if (!RegisterClassExW(&cls) && GetLastError() != ERROR_CLASS_ALREADY_EXISTS) return false;
  WindowState state{report, export_directory};
  HDC screen = GetDC(nullptr);
  if (screen) state.scale = GetDeviceCaps(screen, LOGPIXELSY);
  state.scale = std::clamp(state.scale, 96, 384);
  const wchar_t* display_face = font_face(screen, L"Segoe UI Variable Display");
  const wchar_t* body_face = font_face(screen, L"Segoe UI Variable Text");
  state.title_font = ui_font(state, 18, FW_SEMIBOLD, display_face);
  state.status_font = ui_font(state, 26, FW_SEMIBOLD, display_face);
  state.button_font = ui_font(state, 13, FW_SEMIBOLD, body_face);
  state.small_font = ui_font(state, 12, FW_NORMAL, body_face);
  RECT work{};
  SystemParametersInfoW(SPI_GETWORKAREA, 0, &work, 0);
  const int width = state.px(420), height = state.px(280);
  state.panel_width = width;
  state.panel_height = height;
  const int left = work.left + (work.right - work.left - width) / 2;
  const int top = work.top + (work.bottom - work.top - height) / 2;
  const auto preferences = glass_preferences();
  // Blur the whole backdrop, then apply tint inside it. Cross-fading with the
  // unblurred desktop would cancel the glass blur at the usual 76% transparency.
  state.backdrop_opacity = preferences.transparency==100?0:255;
  if (screen) {
    // Only sample four pixels under the future popup for initial text contrast.
    int red = 0, green = 0, blue = 0, count = 0;
    for (int column : {1, 3}) for (int row : {1, 3}) {
      const COLORREF sampled = GetPixel(screen, left + column * width / 4, top + row * height / 4);
      if (sampled == CLR_INVALID) continue;
      red += GetRValue(sampled);
      green += GetGValue(sampled);
      blue += GetBValue(sampled);
      ++count;
    }
    const int light = (red * 2 + green * 7 + blue) / 10;
    if (count) state.desktop_color = RGB(red / count, green / count, blue / count);
    state.light_scene = count > 0 && (light / count) * preferences.transparency / 100 > 122;
    try { state.desktop.capture(screen, {left, top, left + width, top + height}, preferences); }
    catch (...) { }
    ReleaseDC(nullptr, screen);
  }
  const std::wstring title = std::wstring(L"Adnin - ") + (report.preview ? L"preview - " : L"")
                             + (report.status == 0 ? translated(L"success",L"成功",L"成功") : translated(L"failed",L"失败",L"失敗"));
  WNDCLASSW glass_class{};
  glass_class.hInstance = instance;
  glass_class.lpfnWndProc = backdrop_proc;
  glass_class.lpszClassName = glass_backdrop_class;
  if (RegisterClassW(&glass_class) || GetLastError() == ERROR_CLASS_ALREADY_EXISTS) {
    constexpr DWORD companion_style = WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE | WS_EX_TRANSPARENT | WS_EX_LAYERED;
    state.backdrop = CreateWindowExW(companion_style, glass_backdrop_class, L"", WS_POPUP,
        left, top, width, height, nullptr, nullptr, instance, nullptr);
  }
  // A timed success notification must not take keyboard focus from gameplay.
  // Failure remains interactive so its diagnostic-export controls are reachable.
  const DWORD extended_style = WS_EX_APPWINDOW | WS_EX_LAYERED
                               | (report.status == 0 ? WS_EX_NOACTIVATE : 0);
  HWND window = CreateWindowExW(extended_style, result_window_class, title.c_str(),
                                WS_POPUP | WS_SYSMENU | WS_MINIMIZEBOX,
                                left, top, width, height, state.backdrop, nullptr, instance, &state);
  if (window) {
    // Both windows use the same outline. Suppress any separate system corner
    // treatment or nonclient border that could appear behind the glass edge.
    constexpr DWORD custom_corners = 1;
    constexpr DWORD no_border = 0xFFFFFFFE;
    DwmSetWindowAttribute(window, 33, &custom_corners, sizeof(custom_corners));
    DwmSetWindowAttribute(window, 34, &no_border, sizeof(no_border));
    const auto window_shape = smooth_corners({0, 0, static_cast<double>(width), static_cast<double>(height)},
        state.px(panel_corner_dip));
    clip_glass_window(window, window_shape);
    if (state.backdrop) {
      DwmSetWindowAttribute(state.backdrop, 33, &custom_corners, sizeof(custom_corners));
      DwmSetWindowAttribute(state.backdrop, 34, &no_border, sizeof(no_border));
      clip_glass_window(state.backdrop, window_shape);
      SetWindowLongPtrW(state.backdrop, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(&state.desktop));
      align_backdrop(state, window);
    }
    const int close_size = state.px(close_button_size_dip);
    const int close_offset = state.px(close_button_inset_dip) - close_size / 2;
    const HWND close_button = CreateWindowExW(0, L"BUTTON", translated(L"Close",L"关闭",L"關閉"), WS_CHILD | WS_VISIBLE | WS_TABSTOP | BS_OWNERDRAW,
                    width - close_offset - close_size, close_offset, close_size, close_size, window,
                    reinterpret_cast<HMENU>(static_cast<INT_PTR>(close_button_id)), instance, nullptr);
    if (close_button) SetWindowSubclass(close_button, track_button, 1, reinterpret_cast<DWORD_PTR>(&state));
    if (report.status != 0) {
      const HWND export_button = CreateWindowExW(0, L"BUTTON", translated(L"Export log",L"导出日志",L"匯出紀錄"), WS_CHILD | WS_VISIBLE | WS_TABSTOP | BS_OWNERDRAW,
                      state.px(98), state.px(171), state.px(224), state.px(68), window,
                      reinterpret_cast<HMENU>(static_cast<INT_PTR>(export_button_id)), instance, nullptr);
      if (export_button) SetWindowSubclass(export_button, track_button, 1, reinterpret_cast<DWORD_PTR>(&state));
    } else {
      if (const HWND hint = CreateWindowExW(0, L"STATIC", L"/config to open",
          WS_CHILD | WS_VISIBLE | SS_CENTER | SS_NOPREFIX,
          state.px(20), state.px(185), state.px(380), state.px(20), window,
          reinterpret_cast<HMENU>(static_cast<INT_PTR>(config_hint_id)), instance, nullptr)) {
        SendMessageW(hint, WM_SETFONT, reinterpret_cast<WPARAM>(state.small_font), FALSE);
      }
      state.countdown = CreateWindowExW(0, L"STATIC", L"", WS_CHILD | WS_VISIBLE | SS_CENTER,
                                        state.px(20), state.px(205), state.px(380), state.px(25), window,
                                        reinterpret_cast<HMENU>(static_cast<INT_PTR>(countdown_label_id)),
                                        instance, nullptr);
      if (state.countdown)
        SendMessageW(state.countdown, WM_SETFONT, reinterpret_cast<WPARAM>(state.small_font), FALSE);
    }
    SendMessageW(window, WM_CHANGEUISTATE, MAKEWPARAM(UIS_SET, UISF_HIDEFOCUS), 0);
    opacity(state, window, 0);
    const bool timer_ready = SetTimer(window, animation_timer, animation_tick_ms, nullptr) != 0;
    if (!timer_ready || !state.layered) {
      opacity(state, window, 255);
      state.phase = Phase::visible;
      if (timer_ready && report.status == 0) countdown(state, 2);
      else KillTimer(window, animation_timer);
    }
    ShowWindow(window, report.status == 0 ? SW_SHOWNOACTIVATE : SW_SHOWNORMAL);
    UpdateWindow(window);
    state.phase_started = GetTickCount64();
    MSG message{};
    BOOL message_status = 0;
    while ((message_status = GetMessageW(&message, nullptr, 0, 0)) > 0) {
      if (message.message == WM_KEYDOWN || message.message == WM_SYSKEYDOWN)
        focus_cues(state, window, true);
      else if (message.message == WM_LBUTTONDOWN || message.message == WM_RBUTTONDOWN
                 || message.message == WM_MBUTTONDOWN || message.message == WM_XBUTTONDOWN
                 || message.message == WM_NCLBUTTONDOWN)
        focus_cues(state, window, false);
      if (message.message == WM_KEYDOWN && message.wParam == VK_ESCAPE) {
        SendMessageW(window, WM_CLOSE, 0, 0);
        continue;
      }
      if (message.message == WM_KEYDOWN && message.wParam == VK_TAB) {
        // A custom top-level window can initially hold focus itself. Start at
        // the first tab stop instead of letting dialog navigation reselect it.
        SendMessageW(window, WM_NEXTDLGCTL, GetKeyState(VK_SHIFT) < 0, FALSE);
        continue;
      }
      if (!IsDialogMessageW(window, &message)) {
        TranslateMessage(&message);
        DispatchMessageW(&message);
      }
    }
    // Keep a failed message pump from leaving a window referring to this stack state.
    if (IsWindow(window)) DestroyWindow(window);
    if (message_status == -1) window = nullptr;
  }
  if (state.backdrop && IsWindow(state.backdrop)) DestroyWindow(state.backdrop);
  if (state.title_font) DeleteObject(state.title_font);
  if (state.status_font) DeleteObject(state.status_font);
  if (state.button_font) DeleteObject(state.button_font);
  if (state.small_font) DeleteObject(state.small_font);
  return window != nullptr;
}
}  // namespace adnin
