"""End-to-end test against the packaged component under test-ibus.sh only."""
import os
from pathlib import Path
import subprocess
import time

import gi

gi.require_version('IBus', '1.0')
gi.require_version('Gtk', '3.0')
from gi.repository import GLib, Gtk, IBus


def wait_for(test, timeout=3):
    deadline = time.monotonic() + timeout
    context = GLib.MainContext.default()
    while time.monotonic() < deadline:
        while context.pending():
            context.iteration(False)
        if test():
            return
        time.sleep(.01)
    raise AssertionError(f'Condition not met after {timeout} seconds')


def settle():
    end = time.monotonic() + .08
    wait_for(lambda: time.monotonic() > end)


def test_context(bus):
    client = bus.create_input_context('FlyInput test editor')
    caps = IBus.Capabilite
    client.set_capabilities(caps.PREEDIT_TEXT | caps.LOOKUP_TABLE | caps.AUXILIARY_TEXT | caps.FOCUS | caps.PROPERTY)
    commits, preedit, lookup, notes = [], [], [], []
    modes, badges, learning = [], [], []

    def register_modes(client, props):
        mode = props.get(0)
        if mode and mode.get_key() == 'InputMode':
            modes.append(mode.get_symbol().get_text())
            toggle = props.get(2)
            if toggle and toggle.get_key() == 'Learning':
                learning.append(toggle.get_state() == IBus.PropState.CHECKED)

    def read_hint(client, value, visible):
        if visible:
            notes.append(value.get_text())
            attr = value.get_attributes().get(0)
            if attr and attr.get_attr_type() == IBus.AttrType.BACKGROUND:
                badges.append((notes[-1][attr.get_start_index():attr.get_end_index()], attr.get_value()))

    client.connect('register-properties', register_modes)
    client.connect('commit-text', lambda c, t: commits.append(t.get_text()))
    client.connect('update-preedit-text', lambda c, t, pos, visible: preedit.append(t.get_text() if visible else ''))
    client.connect('update-auxiliary-text', read_hint)
    client.connect('update-lookup-table', lambda c, table, visible: lookup.append([
        table.get_candidate(i).get_text() for i in range(table.get_number_of_candidates())]))
    client.focus_in()
    assert bus.set_global_engine('flyinput')
    wait_for(lambda: client.get_engine().get_name() == 'flyinput')
    assert client.get_engine().get_symbol() == '飞语'

    def key(k, state=0):
        return client.process_key_event(ord(k) if isinstance(k, str) else k, 0, state)

    def type_code(code):
        for char in code:
            assert key(char), f'Not handled: {char}'
        settle()

    type_code('nihao')
    assert preedit[-1] == 'nihao' and lookup[-1][0] == '你好', (preedit, lookup)
    assert modes[-1] == '飞拼' and notes[-1].startswith('🟢 飞语 · 拼音'), (modes, notes)
    assert badges[-1] == (' 飞语 ', 0x087A49), badges
    type_code(' ')
    assert commits == ['你好'] and lookup[-1][0] == '世界'
    assert notes[-1].startswith('🟢 飞语 · 联想'), notes[-1]
    assert key(IBus.KEY_Down)
    type_code(' ')
    assert commits[-1] == '世界'
    type_code('nihao ')
    assert key(IBus.KEY_Down)
    type_code(str(lookup[-1].index('吗') + 1) + 'nihao ')
    assert commits[-2:] == ['吗', '你好'] and lookup[-1][0] == '吗'
    for code, word in [('weix', '微信'), ('ciku', '词库'), ('jianpan', '键盘'), ('damoxing', '大模型')]:
        type_code(code)
        assert lookup[-1][0] == word, (code, lookup[-1])
        assert key(IBus.KEY_Escape)
    type_code('yao=')
    paged = lookup[-1][0]
    type_code('1yao')
    assert commits[-1] == paged and lookup[-1][0] == paged
    type_code(str(lookup[-1].index('妖') + 1))
    assert commits[-1] == '妖'
    ctrl = IBus.ModifierType.CONTROL_MASK
    assert key(';', ctrl)
    type_code('926')
    assert key(IBus.KEY_Tab)
    settle()
    assert modes[-1] == '飞九' and notes[-1].startswith('🟢 飞语 · 九键'), (modes, notes)
    # The paged selection on QWERTY also moved to the front of the filtered T9 list.
    assert 'yao' in notes[-1] and lookup[-1][0] == '妖', (notes, lookup[-1])
    type_code('a64426 ')
    assert commits[-2:] == ['妖', '你好']
    assert key(';', ctrl)
    type_code('ni')
    assert key(IBus.KEY_Escape)
    assert not key('c', ctrl) and not key('x', IBus.ModifierType.MOD1_MASK)
    assert not key('a', IBus.ModifierType.RELEASE_MASK)
    for _ in range(2):
        key(IBus.KEY_Shift_L)
        key(IBus.KEY_Shift_L, IBus.ModifierType.RELEASE_MASK)
        settle()
        assert modes[-1] == ('飞英' if _ == 0 else '飞拼'), modes
        if _ == 0:
            assert not key('n') and not key('.')
    type_code('ni')
    old = commits.copy()
    purpose = IBus.InputPurpose
    for p in (purpose.PASSWORD, purpose.PIN, purpose.DIGITS, purpose.NUMBER, purpose.EMAIL, purpose.URL):
        client.set_content_type(p, 0)
        settle()
        assert not key('n') and not key('2') and not key('.') and not key(' '), p
    client.set_content_type(purpose.FREE_FORM, IBus.InputHints.PRIVATE)
    settle()
    assert not key('a') and not key('?')
    client.set_content_type(purpose.FREE_FORM, 0)
    settle()
    assert not key(' ') and commits == old
    type_code('zhong')
    client.focus_out()
    settle()
    client.focus_in()
    settle()
    assert not key(' ') and commits == old
    type_code('zg.')
    assert commits[-1] == '中国。'

    type_code('yao')
    assert lookup[-1][0] == '妖'
    type_code(' yao yao yao')
    assert '要' in lookup[-1][1:]
    type_code(str(lookup[-1].index('要') + 1) + 'yao')
    assert commits[-1] == '要' and lookup[-1][0] == '要', lookup[-1]
    assert key(IBus.KEY_Escape)
    type_code('nihaoshijie')
    assert '你好' in lookup[-1] and '你' in lookup[-1], lookup[-1]
    type_code(str(lookup[-1].index('你好') + 1))
    assert commits[-1] == '你好' and preedit[-1] == 'shijie', (commits, preedit)
    assert '世' in lookup[-1] or '是' in lookup[-1]
    for _ in range(20):
        if '世' in lookup[-1]:
            break
        type_code('=')
    type_code(str(lookup[-1].index('世') + 1))
    assert commits[-1] == '世' and preedit[-1] == 'jie', (commits, preedit)
    type_code(' ')
    assert preedit[-1] == ''
    print('IBus: recent correction, prefix word, paged character and remaining preedit passed')
    type_code('xian')
    assert lookup[-1][0] == '先'
    for _ in range(3):
        if '西' in lookup[-1]:
            break
        type_code('=')
    type_code(str(lookup[-1].index('西') + 1))
    assert commits[-1] == '西' and preedit[-1] == 'an', (commits, preedit)
    type_code(str(lookup[-1].index('安') + 1) + 'xian')
    assert commits[-1] == '安' and lookup[-1][0] == '西安'
    assert key(IBus.KEY_Escape)
    print('IBus: xian → 西 + an → 西安, learned immediately')
    assert learning[-1]
    type_code('shipin')
    assert lookup[-1][:2] == ['食品', '视频'], lookup[-1]
    type_code(' shipin shipin sp')
    type_code(str(lookup[-1].index('视频') + 1) + 'shipin')
    assert commits[-1] == '视频' and lookup[-1][0] == '视频'
    client.property_activate('Learning', IBus.PropState.UNCHECKED)
    wait_for(lambda: not learning[-1] and lookup[-1][0] == '食品')
    assert preedit[-1] == 'shipin'
    type_code('3')
    assert commits[-1] == '饰品'
    client.property_activate('Learning', IBus.PropState.CHECKED)
    wait_for(lambda: learning[-1])
    type_code('sp')
    assert lookup[-1][0] == '视频', lookup[-1]
    assert key(IBus.KEY_Escape)
    assert key(';', ctrl)
    type_code('744746')
    assert lookup[-1][0] == '视频', lookup[-1]
    assert key(IBus.KEY_Escape)
    assert key(';', ctrl)
    type_code('shipin')
    assert lookup[-1][:3] == ['视频', '食品', '饰品'], lookup[-1]
    client.property_activate('ClearLearning', IBus.PropState.UNCHECKED)
    wait_for(lambda: lookup[-1][0] == '食品')
    type_code('2')
    assert commits[-1] == '视频'
    print('IBus learning: 食品 → 视频 after one choice, initials/T9, disable, resume and clear passed')
    client.focus_out()
    client.destroy()
    print('IBus: green badge, mode symbols, preedit, lookup, commits, associations, T9, paging, shortcuts, private fields and focus isolation passed')


def test_gtk(bus):
    window = Gtk.Window(title='FlyInput GTK test')
    field = Gtk.Entry()
    window.add(field)
    window.show_all()
    field.grab_focus()
    window.present()
    settle()
    assert bus.set_global_engine('flyinput')
    settle()
    # A real, separate GTK input widget. xdotool runs only on the private Xvfb display.
    subprocess.run(['xdotool', 'windowfocus', str(window.get_window().get_xid())], check=True)
    settle()
    def type_keys(expected, *keys):
        subprocess.run(['xdotool', 'key', '--delay', '45', *keys], check=True)
        # X delivered the keys, but the GTK input context still needs to process IBus replies.
        try:
            wait_for(lambda: field.get_text() == expected)
        except AssertionError:
            raise AssertionError((expected, field.get_text())) from None

    type_keys('你好', *'nihao', 'space')
    type_keys('你好妖', 'ctrl+semicolon', *'926', 'Tab', 'j')
    type_keys('你好妖你好', *'64426', 'space')
    # A second editor gets the first editor's learned order but no leftover preedit.
    type_keys('你好妖你好视频', 'ctrl+semicolon', *'shipin', 'space')
    type_keys('你好妖你好视频test', 'Shift_L', *'test')
    print('GTK: entry received', field.get_text())
    window.destroy()


if __name__ == '__main__':
    root = Path(os.environ['HOME'])
    assert root.name.startswith('ibus-test.') and root.parent == Path.cwd() / 'build'
    assert os.environ['IBUS_ADDRESS'] == 'unix:path=' + str(root / 'run/ibus.sock')
    IBus.init()
    bus = IBus.Bus.new()
    assert bus.is_connected() and [e.get_name() for e in bus.list_engines()] == ['flyinput']
    test_context(bus)
    test_gtk(bus)
