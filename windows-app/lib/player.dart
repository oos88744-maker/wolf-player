import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:media_kit/media_kit.dart';
import 'package:media_kit_video/media_kit_video.dart';
import 'api.dart';
import 'main.dart';
import 'store.dart';
import 'sync.dart';

class PlayerScreen extends StatefulWidget {
  final Account account;
  final List<Item> list;
  final int index;
  final bool track;
  final String? seriesId;
  const PlayerScreen(
      {super.key, required this.account, required this.list, required this.index, this.track = true, this.seriesId});
  @override
  State<PlayerScreen> createState() => _PlayerScreenState();
}

class _PlayerScreenState extends State<PlayerScreen> {
  final player = Player(configuration: const PlayerConfiguration(bufferSize: 64 * 1024 * 1024, title: 'OS Player'));
  late final VideoController vc = VideoController(player);
  final videoKey = GlobalKey<VideoState>();
  final subs = <StreamSubscription>[];
  Player? cPlayer;
  String? commName;
  late int index = widget.index;
  String msg = '';
  Timer? retryT, msgT, syncT;
  final titleN = ValueNotifier<String>('');
  final commN = ValueNotifier<String?>(null);
  Duration? pendingSeek;
  int lastSaved = 0;

  Account get acc => widget.account;
  Item get cur => widget.list[index];
  bool get isLive => cur.kind == Kind.live;
  NativePlayer get np => player.platform as NativePlayer;

  @override
  void initState() {
    super.initState();
    _setup();
  }

  Future<void> _setup() async {
    await np.setProperty('user-agent', Api.ua);
    await np.setProperty('network-timeout', '20');
    if (Store.audioLang.isNotEmpty) await np.setProperty('alang', Store.audioLang);
    if (Store.subLang.isNotEmpty) await np.setProperty('slang', Store.subLang);
    await player.setVolume(Store.volume);
    subs.add(player.stream.error.listen((e) {
      flash('تعذر التشغيل${isLive ? ' — إعادة المحاولة...' : ''}', 4);
      if (isLive) {
        retryT?.cancel();
        retryT = Timer(const Duration(seconds: 5), () => play(index));
      }
    }));
    subs.add(player.stream.completed.listen((done) {
      if (done && isLive) {
        retryT?.cancel();
        retryT = Timer(const Duration(seconds: 2), () => play(index));
      } else if (done && index + 1 < widget.list.length && cur.kind == Kind.episode) {
        play(index + 1);
      }
    }));
    subs.add(player.stream.duration.listen((d) {
      final s = pendingSeek;
      if (s != null && d > Duration.zero) {
        pendingSeek = null;
        player.seek(s);
      }
    }));
    subs.add(player.stream.position.listen((pos) {
      if (isLive || pendingSeek != null) return;
      final sec = pos.inSeconds;
      if ((sec - lastSaved).abs() >= 5) {
        lastSaved = sec;
        final dur = player.state.duration.inSeconds;
        Store.setPos(acc, cur, sec, dur);
        Sync.pos(cur, sec, dur, dur > 0 && sec >= dur - 60);
      }
    }));
    subs.add(player.stream.volume.listen((v) {
      if (commName == null && v > 0) Store.volume = v;
    }));
    play(index);
    syncT = Timer.periodic(const Duration(seconds: 60), (_) => Sync.flush(acc));
  }

  void flash(String t, [int secs = 2]) {
    if (!mounted) return;
    setState(() => msg = t);
    msgT?.cancel();
    msgT = Timer(Duration(seconds: secs), () {
      if (mounted) setState(() => msg = '');
    });
  }

  void savePos() {
    if (isLive || pendingSeek != null) return;
    final pos = player.state.position.inSeconds, dur = player.state.duration.inSeconds;
    if (pos > 5) {
      Store.setPos(acc, cur, pos, dur);
      Sync.pos(cur, pos, dur, dur > 0 && pos >= dur - 60);
    }
  }

  void play(int i) {
    if (widget.list.isEmpty) return;
    retryT?.cancel();
    savePos();
    setState(() => index = i.clamp(0, widget.list.length - 1));
    titleN.value = cur.name;
    if (widget.track) {
      Store.addRecent(acc, cur);
      if (cur.kind == Kind.movie) Sync.recent(cur);
    }
    if (widget.seriesId != null) {
      Store.setLastEp(acc, widget.seriesId!, cur.id);
      Sync.lastEp(widget.seriesId!, cur.key);
    }
    // استكمال من آخر مكان وقفت عنده
    pendingSeek = null;
    lastSaved = 0;
    if (!isLive) {
      final pos = Store.getPos(acc, cur), dur = Store.getDur(acc, cur);
      if (pos > 10 && (dur == 0 || pos < dur - 30)) {
        pendingSeek = Duration(seconds: pos);
        flash('⏯ استكمال من ${_fmt(pos)}', 3);
      }
    }
    player.open(Media(Api.streamUrl(acc, cur, liveExt: Store.liveExt)));
  }

  static String _fmt(int s) {
    final h = s ~/ 3600, m = (s % 3600) ~/ 60, sec = s % 60;
    String two(int x) => x.toString().padLeft(2, '0');
    return h > 0 ? '$h:${two(m)}:${two(sec)}' : '${two(m)}:${two(sec)}';
  }

  // ---------------- الصوتيات والترجمة ----------------

  String _label(String? title, String? lang, int i, String prefix) {
    final parts = [title, lang].where((e) => e != null && e.isNotEmpty).toList();
    return parts.isEmpty ? '$prefix ${i + 1}' : '$prefix ${i + 1} • ${parts.join(' • ')}';
  }

  void audioDialog() {
    final tracks = player.state.tracks.audio.where((t) => t.id != 'auto' && t.id != 'no').toList();
    final curId = player.state.track.audio.id;
    showDialog(
      context: context,
      builder: (c) => SimpleDialog(title: const Text('🎧 الصوتيات'), children: [
        if (tracks.isEmpty) const Padding(padding: EdgeInsets.all(16), child: Text('ما فيه صوتيات إضافية')),
        for (var i = 0; i < tracks.length; i++)
          SimpleDialogOption(
            child: Text(_label(tracks[i].title, tracks[i].language, i, 'صوت') + (tracks[i].id == curId ? '  ✓' : '')),
            onPressed: () {
              Navigator.pop(c);
              player.setAudioTrack(tracks[i]);
              final l = tracks[i].language ?? '';
              if (l.isNotEmpty && l != 'und') {
                Store.audioLang = l;
                np.setProperty('alang', l);
              }
              flash('🎧 ${_label(tracks[i].title, tracks[i].language, i, 'صوت')}');
            },
          ),
        if (isLive && !acc.isM3u)
          SimpleDialogOption(
            child: Text('🔄 صيغة البث: ${Store.liveExt} — اضغط للتبديل'),
            onPressed: () {
              Navigator.pop(c);
              Store.liveExt = Store.liveExt == 'ts' ? 'm3u8' : 'ts';
              flash('جاري التبديل إلى ${Store.liveExt}...');
              play(index);
            },
          ),
      ]),
    );
  }

  void subDialog() {
    final tracks = player.state.tracks.subtitle.where((t) => t.id != 'auto' && t.id != 'no').toList();
    final curId = player.state.track.subtitle.id;
    showDialog(
      context: context,
      builder: (c) => SimpleDialog(title: const Text('💬 الترجمة'), children: [
        SimpleDialogOption(
          child: Text('إيقاف الترجمة${curId == 'no' ? '  ✓' : ''}'),
          onPressed: () {
            Navigator.pop(c);
            player.setSubtitleTrack(SubtitleTrack.no());
          },
        ),
        if (tracks.isEmpty) const Padding(padding: EdgeInsets.all(16), child: Text('ما فيه ترجمة مضافة لهذا المحتوى')),
        for (var i = 0; i < tracks.length; i++)
          SimpleDialogOption(
            child: Text(_label(tracks[i].title, tracks[i].language, i, 'ترجمة') + (tracks[i].id == curId ? '  ✓' : '')),
            onPressed: () {
              Navigator.pop(c);
              player.setSubtitleTrack(tracks[i]);
              final l = tracks[i].language ?? '';
              if (l.isNotEmpty) {
                Store.subLang = l;
                np.setProperty('slang', l);
              }
            },
          ),
      ]),
    );
  }

  // ---------------- صوت المعلق ----------------

  Future<void> startComm(String name, String url) async {
    final p = cPlayer ??= Player();
    final n = p.platform as NativePlayer;
    await n.setProperty('vid', 'no');
    await n.setProperty('user-agent', Api.ua);
    await n.setProperty('cache', 'yes');
    await n.setProperty('demuxer-max-bytes', '100MiB');
    await p.open(Media(url));
    await p.setVolume(100);
    setState(() => commName = name);
    commN.value = name;
    await player.setVolume(0);
    flash('🎙 $name');
  }

  Future<void> stopComm() async {
    await cPlayer?.stop();
    setState(() => commName = null);
    commN.value = null;
    await player.setVolume(Store.volume);
    flash('🔈 صوت القناة الأصلي');
  }

  Future<void> shiftComm(int secs) async {
    final p = cPlayer;
    if (p == null || commName == null) return;
    if (secs > 0) {
      await p.pause();
      flash('⏳ تأخير المعلق $secs ثواني', secs);
      await Future.delayed(Duration(seconds: secs));
      await p.play();
    } else {
      await (p.platform as NativePlayer).command(['seek', '${-secs}', 'relative']);
      flash('⏩ تقديم المعلق ${-secs} ثواني');
    }
  }

  void commDialog() {
    final list = Store.comms;
    showDialog(
      context: context,
      builder: (c) => SimpleDialog(title: const Text('🎙 صوت المعلق'), children: [
        SimpleDialogOption(
          child: Text('🔈 صوت القناة الأصلي${commName == null ? '  ✓' : ''}'),
          onPressed: () {
            Navigator.pop(c);
            stopComm();
          },
        ),
        for (final e in list)
          SimpleDialogOption(
            child: Row(children: [
              Expanded(child: Text('🎙 ${e[0]}${commName == e[0] ? '  ✓' : ''}')),
              IconButton(
                icon: const Icon(Icons.delete_outline, size: 20),
                onPressed: () {
                  Store.comms = Store.comms.where((x) => x[1] != e[1]).toList();
                  Navigator.pop(c);
                  commDialog();
                },
              ),
            ]),
            onPressed: () {
              Navigator.pop(c);
              startComm(e[0], e[1]);
            },
          ),
        if (commName != null) ...[
          const Divider(),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16),
            child: Wrap(spacing: 8, runSpacing: 8, children: [
              for (final s in [2, 5, 10])
                OutlinedButton(onPressed: () => shiftComm(s), child: Text('أخّر $s ث')),
              for (final s in [2, 5, 10])
                OutlinedButton(onPressed: () => shiftComm(-s), child: Text('قدّم $s ث')),
            ]),
          ),
        ],
        const Divider(),
        SimpleDialogOption(
          child: const Text('➕ إضافة رابط صوت'),
          onPressed: () {
            Navigator.pop(c);
            addCommDialog();
          },
        ),
      ]),
    );
  }

  void addCommDialog() {
    final name = TextEditingController(), url = TextEditingController();
    showDialog(
      context: context,
      builder: (c) => AlertDialog(
        title: const Text('إضافة صوت معلق'),
        content: Column(mainAxisSize: MainAxisSize.min, children: [
          TextField(controller: name, decoration: const InputDecoration(hintText: 'الاسم (مثال: المعلق العربي)')),
          const SizedBox(height: 10),
          TextField(controller: url, textDirection: TextDirection.ltr, decoration: const InputDecoration(hintText: 'رابط البث الصوتي')),
        ]),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c), child: const Text('إلغاء')),
          FilledButton(
            onPressed: () {
              final n = name.text.trim(), u = url.text.trim();
              if (u.isEmpty) return;
              Store.comms = [...Store.comms, [n.isEmpty ? 'صوت ${Store.comms.length + 1}' : n, u]];
              Navigator.pop(c);
              startComm(n.isEmpty ? 'صوت' : n, u);
            },
            child: const Text('حفظ وتشغيل'),
          ),
        ],
      ),
    );
  }

  // ---------------- قائمة القنوات ----------------

  void channelsDialog() {
    final q = ValueNotifier<String>('');
    showDialog(
      context: context,
      builder: (c) => AlertDialog(
        title: TextField(
          autofocus: true,
          onChanged: (v) => q.value = v.trim().toLowerCase(),
          decoration: const InputDecoration(prefixIcon: Icon(Icons.search), hintText: 'بحث في القائمة'),
        ),
        content: SizedBox(
          width: 460,
          height: 520,
          child: ValueListenableBuilder<String>(
            valueListenable: q,
            builder: (_, t, __) {
              final idxs = [
                for (var i = 0; i < widget.list.length; i++)
                  if (t.isEmpty || widget.list[i].name.toLowerCase().contains(t)) i
              ];
              return ListView.builder(
                controller: ScrollController(initialScrollOffset: t.isEmpty ? (index * 48.0 - 200).clamp(0.0, double.infinity) : 0),
                itemExtent: 48,
                itemCount: idxs.length,
                itemBuilder: (_, k) {
                  final i = idxs[k];
                  return ListTile(
                    selected: i == index,
                    selectedTileColor: kGold.withOpacity(.15),
                    title: Text(widget.list[i].name, maxLines: 1, overflow: TextOverflow.ellipsis),
                    onTap: () {
                      Navigator.pop(c);
                      play(i);
                    },
                  );
                },
              );
            },
          ),
        ),
      ),
    );
  }

  // ---------------- الواجهة ----------------

  void back() {
    final v = videoKey.currentState;
    if (v != null && v.isFullscreen()) {
      v.exitFullscreen();
    } else {
      Navigator.of(context).maybePop();
    }
  }

  void seekBy(int secs) {
    final p = player.state.position + Duration(seconds: secs);
    player.seek(p < Duration.zero ? Duration.zero : p);
  }

  void volBy(double d) => player.setVolume((player.state.volume + d).clamp(0, 100).toDouble());

  Map<ShortcutActivator, VoidCallback> get keys => {
        const SingleActivator(LogicalKeyboardKey.space): () => player.playOrPause(),
        const SingleActivator(LogicalKeyboardKey.mediaPlayPause): () => player.playOrPause(),
        const SingleActivator(LogicalKeyboardKey.arrowRight): () {
          if (!isLive) seekBy(10);
        },
        const SingleActivator(LogicalKeyboardKey.arrowLeft): () {
          if (!isLive) seekBy(-10);
        },
        const SingleActivator(LogicalKeyboardKey.arrowUp): () {
          if (isLive) {
            play(index - 1);
          } else {
            volBy(5);
          }
        },
        const SingleActivator(LogicalKeyboardKey.arrowDown): () {
          if (isLive) {
            play(index + 1);
          } else {
            volBy(-5);
          }
        },
        const SingleActivator(LogicalKeyboardKey.pageUp): () => play(index - 1),
        const SingleActivator(LogicalKeyboardKey.pageDown): () => play(index + 1),
        const SingleActivator(LogicalKeyboardKey.keyF): () => videoKey.currentState?.toggleFullscreen(),
        const SingleActivator(LogicalKeyboardKey.enter): () => videoKey.currentState?.toggleFullscreen(),
        const SingleActivator(LogicalKeyboardKey.escape): back,
        const SingleActivator(LogicalKeyboardKey.backspace): back,
        const SingleActivator(LogicalKeyboardKey.keyA): audioDialog,
        const SingleActivator(LogicalKeyboardKey.keyS): subDialog,
        const SingleActivator(LogicalKeyboardKey.keyC): commDialog,
        const SingleActivator(LogicalKeyboardKey.keyL): channelsDialog,
        const SingleActivator(LogicalKeyboardKey.keyM): () => player.setVolume(player.state.volume > 0 ? 0 : Store.volume),
      };

  MaterialDesktopVideoControlsThemeData get theme => MaterialDesktopVideoControlsThemeData(
        seekBarThumbColor: kGold,
        seekBarPositionColor: kGold,
        toggleFullscreenOnDoublePress: true,
        keyboardShortcuts: keys,
        topButtonBar: [
          MaterialDesktopCustomButton(onPressed: back, icon: const Icon(Icons.arrow_back)),
          const SizedBox(width: 12),
          // ValueListenableBuilder عشان الاسم يتحدّث حتى في ملء الشاشة
          Expanded(
            child: ValueListenableBuilder<String>(
              valueListenable: titleN,
              builder: (_, t, __) => Text(t,
                  maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(color: Colors.white, fontSize: 18)),
            ),
          ),
          ValueListenableBuilder<String?>(
            valueListenable: commN,
            builder: (_, c, __) => c == null
                ? const SizedBox.shrink()
                : Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 8),
                    child: Text('🎙 $c', style: const TextStyle(color: kGold)),
                  ),
          ),
          if (isLive)
            const Padding(
              padding: EdgeInsets.symmetric(horizontal: 8),
              child: Text('● مباشر', style: TextStyle(color: Colors.redAccent)),
            ),
        ],
        bottomButtonBar: [
          if (widget.list.length > 1)
            MaterialDesktopCustomButton(onPressed: () => play(index - 1), icon: const Icon(Icons.skip_previous)),
          const MaterialDesktopPlayOrPauseButton(),
          if (widget.list.length > 1)
            MaterialDesktopCustomButton(onPressed: () => play(index + 1), icon: const Icon(Icons.skip_next)),
          const MaterialDesktopVolumeButton(),
          if (!isLive) const MaterialDesktopPositionIndicator(),
          const Spacer(),
          MaterialDesktopCustomButton(onPressed: audioDialog, icon: const Icon(Icons.audiotrack)),
          MaterialDesktopCustomButton(onPressed: subDialog, icon: const Icon(Icons.subtitles)),
          MaterialDesktopCustomButton(
              onPressed: commDialog, icon: Icon(Icons.mic, color: commName != null ? kGold : null)),
          if (widget.list.length > 1)
            MaterialDesktopCustomButton(onPressed: channelsDialog, icon: const Icon(Icons.list)),
          const MaterialDesktopFullscreenButton(),
        ],
      );

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: Colors.black,
      body: Directionality(
        textDirection: TextDirection.ltr,
        child: MaterialDesktopVideoControlsTheme(
          normal: theme,
          fullscreen: theme,
          child: Stack(children: [
            Video(key: videoKey, controller: vc, controls: MaterialDesktopVideoControls),
            if (msg.isNotEmpty)
              Center(
                child: IgnorePointer(
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 12),
                    decoration: BoxDecoration(color: Colors.black87, borderRadius: BorderRadius.circular(12)),
                    child: Text(msg, textDirection: TextDirection.rtl, style: const TextStyle(color: Colors.white, fontSize: 18)),
                  ),
                ),
              ),
          ]),
        ),
      ),
    );
  }

  @override
  void dispose() {
    savePos();
    Sync.flush(acc);
    syncT?.cancel();
    retryT?.cancel();
    msgT?.cancel();
    for (final s in subs) {
      s.cancel();
    }
    player.dispose();
    cPlayer?.dispose();
    super.dispose();
  }
}
