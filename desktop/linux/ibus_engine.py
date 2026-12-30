#!/usr/bin/python3 -I
"""FlyInput IBus component. Only preedit and commit APIs; no access to surrounding text."""

import json
from pathlib import Path
import select
import subprocess
import sys

import gi

gi.require_version('IBus', '1.0')
from gi.repository import GLib, IBus


class Worker:
    """One offline dictionary process; the Kotlin side keeps separate composition per engine."""
    def __init__(self, loop):
        self.loop = loop
        jar = Path(__file__).resolve().parents[1] / 'share/flyinput/flyinput.jar'
        self.proc = subprocess.Popen(
            ['/usr/bin/java', '-Djava.awt.headless=true', '-Xmx256m', '-jar', str(jar), '--ibus'],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE)

    def read(self, timeout):
        if not select.select([self.proc.stdout], [], [], timeout)[0]:
            raise TimeoutError('No response from the FlyInput engine')
        data = self.proc.stdout.readline(65536)
        if not data.endswith(b'\n'):
            raise EOFError('Incomplete FlyInput response')
        return data

    def request(self, number, key):
        try:
            self.proc.stdin.write(f'{number}\t{key}\n'.encode('ascii'))
            self.proc.stdin.flush()
            return json.loads(self.read(1.0))
        except (OSError, EOFError, ValueError):
            # Never leave an editor waiting on a broken engine, or log the keystroke.
            self.loop.quit()
            return None

    def close(self):
        self.proc.stdin.close()
        try:
            self.proc.wait(timeout=1)
        except subprocess.TimeoutExpired:
            self.proc.kill()
            self.proc.wait()
        self.proc.stdout.close()


M = IBus.ModifierType
SHORTCUTS = M.CONTROL_MASK | M.MOD1_MASK | M.MOD4_MASK | M.SUPER_MASK | M.HYPER_MASK | M.META_MASK | M.MOD5_MASK
P = IBus.InputPurpose
DIRECT = {P.PASSWORD, P.PIN, P.DIGITS, P.PHONE, P.NUMBER, P.EMAIL, P.URL}
SHIFTS = {IBus.KEY_Shift_L, IBus.KEY_Shift_R}
SPECIAL = {
    IBus.KEY_BackSpace: 'BackSpace', IBus.KEY_Escape: 'Escape', IBus.KEY_Tab: 'Tab',
    IBus.KEY_Return: 'Return', IBus.KEY_KP_Enter: 'Return',
    IBus.KEY_Left: 'Left', IBus.KEY_Right: 'Right', IBus.KEY_Up: 'Up', IBus.KEY_Down: 'Down',
    IBus.KEY_Page_Up: 'Page_Up', IBus.KEY_Page_Down: 'Page_Down',
}
text = IBus.Text.new_from_string


def flyinput_hint(hint):
    # GNOME Shell displays plain text; other panels can also render the green badge.
    marker, badge = '🟢', ' 飞语 '
    result = text(f'{marker}{badge}· {hint}')
    start, end = len(marker), len(marker + badge)
    result.append_attribute(IBus.AttrType.BACKGROUND, 0x087A49, start, end)
    result.append_attribute(IBus.AttrType.FOREGROUND, 0xFFFFFF, start, end)
    return result


class Engine(IBus.Engine):
    def __init__(self, connection, worker, number):
        super().__init__(connection=connection, object_path=f'/ai/flyinput/engine/{number}')
        self.worker = worker
        self.number = number
        self.active = False
        self.shift = None
        self.direct = False
        self.mode = 'PINYIN'

    def do_focus_in(self):
        props = IBus.PropList.new()
        # GNOME only displays InputMode symbols shorter than three UTF-16 units.
        symbol = {'PINYIN': '飞拼', 'T9': '飞九', 'ENGLISH': '飞英'}[self.mode]
        props.append(IBus.Property(key='InputMode', label='中英文切换  (Shift)', symbol=symbol))
        props.append(IBus.Property(key='Layout', label='全拼 / 九键  (Ctrl + ;)'))
        state = IBus.PropState.CHECKED if self.worker.learning else IBus.PropState.UNCHECKED
        props.append(IBus.Property(key='Learning', label='个性化排序', prop_type=IBus.PropType.TOGGLE, state=state))
        confirm = IBus.PropList.new()
        confirm.append(IBus.Property(key='ClearLearning', label='确认清除本机选词数据'))
        props.append(IBus.Property(key='ManageLearning', label='清除学习数据…', prop_type=IBus.PropType.MENU,
                                   sub_props=confirm))
        self.register_properties(props)

    def do_property_activate(self, name, state):
        if name == 'InputMode':
            self.send('ToggleLanguage')
        elif name == 'Layout':
            self.send('ToggleLayout')
        elif name in ('Learning', 'ClearLearning'):
            action = 'ClearLearning' if name == 'ClearLearning' else (
                'LearningOn' if state == IBus.PropState.CHECKED else 'LearningOff')
            self.worker.learning = self.worker.request(0, action)
            self.do_focus_in()
            if not self.direct:
                self.send('RefreshRanking')

    def do_set_content_type(self, purpose, hints):
        self.direct = purpose in DIRECT or bool(hints & IBus.InputHints.PRIVATE)
        if self.direct:
            self.do_reset()

    def do_reset(self):
        self.shift = None
        # A confirmed word can still be paired with the next one even when no
        # prediction is visible. Never carry that state into a different field.
        self.send('Reset')

    def do_focus_out(self):
        self.do_reset()

    def do_disable(self):
        self.do_reset()

    def do_destroy(self):
        self.worker.request(self.number, 'Drop')
        IBus.Engine.do_destroy(self)

    def do_process_key_event(self, keyval, keycode, state):
        if self.direct:
            return False
        if state & M.RELEASE_MASK:
            if self.shift == keyval:
                self.shift = None
                self.send('ToggleLanguage')
            return False
        # Shift alone toggles; Shift held for a capital, punctuation or a shortcut does not.
        self.shift = keyval if keyval in SHIFTS and not state & SHORTCUTS else None
        if keyval in SHIFTS:
            return False
        if state & SHORTCUTS:
            if keyval == IBus.KEY_semicolon and state & SHORTCUTS == M.CONTROL_MASK:
                return self.send('ToggleLayout')
            if keyval not in (IBus.KEY_Control_L, IBus.KEY_Control_R):
                self.do_reset()
            return False
        # English in other applications means native pass-through, including their own shortcuts.
        if self.mode == 'ENGLISH':
            return False
        key = SPECIAL.get(keyval)
        if key:
            # Even without a visible suggestion, deletion and cursor movement end
            # a possible word pair. The worker returns unhandled for idle navigation.
            return self.send(key)
        char = IBus.keyval_to_unicode(keyval)
        if ' ' <= char <= '~':
            return self.send(char)
        if keyval not in (IBus.KEY_Control_L, IBus.KEY_Control_R):
            self.do_reset()
        return False

    def do_candidate_clicked(self, index, button, state):
        if self.active and button == 1 and 0 <= index < 9:
            self.send(f'Pick:{index}')

    def do_page_up(self):
        self.send('Page_Up')

    def do_page_down(self):
        self.send('Page_Down')

    def do_cursor_up(self):
        self.send('Up')

    def do_cursor_down(self):
        self.send('Down')

    def send(self, key):
        reply = self.worker.request(self.number, key)
        if not reply:
            return False
        view = reply['view']
        if view['mode'] != self.mode:
            self.mode = view['mode']
            self.do_focus_in()
        if reply['commit']:
            self.commit_text(text(reply['commit']))
        if self.active or view['words']:
            self.draw(view)
        self.active = bool(view['words'])
        return reply['handled']

    def draw(self, view):
        code = view['code']
        preedit = text(code)
        if code:
            preedit.append_attribute(IBus.AttrType.UNDERLINE, IBus.AttrUnderline.SINGLE, 0, len(code))
        self.update_preedit_text_with_mode(preedit, len(code), bool(code), IBus.PreeditFocusMode.CLEAR)
        if not view['words']:
            self.hide_lookup_table()
            self.hide_auxiliary_text()
            return
        cursor = view['selected']
        table = IBus.LookupTable.new(9, max(cursor, 0), cursor >= 0, False)
        table.set_orientation(IBus.Orientation.HORIZONTAL)
        for i, word in enumerate(view['words']):
            table.append_candidate(text(word))
            table.append_label(text(view['labels'][i] if cursor >= 0 else '·'))
        self.update_lookup_table(table, True)
        hint = '联想  ↓ 选词' if not code else ('九键' if self.mode == 'T9' else '拼音')
        if view['readings']:
            reading = view['filter'] or '全部'
            hint += f'  {reading}  [Tab 筛选]'
        if view['pages'] > 1:
            hint += f"  {view['page']}/{view['pages']}  [-/=]"
        self.update_auxiliary_text(flyinput_hint(hint), True)


class Factory(IBus.Factory):
    def __init__(self, bus, worker):
        super().__init__(connection=bus.get_connection(), object_path=IBus.PATH_FACTORY)
        self.worker = worker
        self.number = 0

    def do_create_engine(self, name):
        if name != 'flyinput':
            return None
        self.number += 1
        return Engine(self.get_connection(), self.worker, self.number)


def main():
    IBus.init()
    bus = IBus.Bus.new()
    if not bus.is_connected():
        sys.exit('IBus is not running')
    loop = GLib.MainLoop()
    bus.connect('disconnected', lambda *_: loop.quit())
    worker = Worker(loop)
    try:
        if worker.read(10) != b'READY\n':
            sys.exit('FlyInput dictionary initialization failed')
        worker.learning = worker.request(0, 'LearningStatus')
        factory = Factory(bus, worker)
        bus.request_name('org.freedesktop.IBus.FlyInput', 0)
        loop.run()
        factory.destroy()
    finally:
        worker.close()


if __name__ == '__main__':
    main()
