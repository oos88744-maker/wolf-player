import 'package:flutter/material.dart';
import 'api.dart';
import 'main.dart';
import 'player.dart';
import 'store.dart';
import 'sync.dart';
import 'updater.dart';

class HomeScreen extends StatefulWidget {
  final Account account;
  const HomeScreen({super.key, required this.account});
  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> {
  static const tabs = [
    (Kind.live, 'مباشر', Icons.live_tv),
    (Kind.movie, 'أفلام', Icons.movie),
    (Kind.series, 'مسلسلات', Icons.video_library),
    (-1, 'مفضلة', Icons.star),
    (-2, 'الأخيرة', Icons.history),
  ];

  int tabIdx = 0;
  String info = '';
  List<Item> cats = [];
  String catId = '';
  List<Item> items = [];
  List<Item> allItems = [];
  bool loading = false;
  String error = '';
  final search = TextEditingController();

  Account get acc => widget.account;
  int get tab => tabs[tabIdx].$1;

  @override
  void initState() {
    super.initState();
    Api.login(acc).then((t) {
      if (mounted) setState(() => info = t);
    }).catchError((e) {
      if (mounted) setState(() => info = '$e'.replaceFirst('Exception: ', ''));
    });
    openTab(0);
    WidgetsBinding.instance.addPostFrameCallback((_) => Updater.check(context));
    syncNow();
  }

  /// مزامنة مع الجوال والشاشة
  Future<void> syncNow() async {
    await Sync.flush(acc);
    final changed = await Sync.pull(acc);
    if (!mounted) return;
    if (changed && tab == -2) {
      setState(() => items = allItems = Store.recent(acc));
    } else if (changed) {
      setState(() {});
    }
  }

  Future<void> openTab(int i) async {
    setState(() {
      tabIdx = i;
      cats = [];
      catId = '';
      items = [];
      error = '';
      search.clear();
    });
    if (tab == -1) {
      setState(() => items = allItems = Store.favs(acc));
      return;
    }
    if (tab == -2) {
      setState(() => items = allItems = Store.recent(acc));
      return;
    }
    setState(() => loading = true);
    try {
      final c = await Api.categories(acc, tab);
      final all = await Api.all(acc, tab);
      if (!mounted || tabs[tabIdx].$1 != tab) return;
      setState(() {
        cats = c;
        allItems = all;
        items = all;
        loading = false;
      });
    } catch (e) {
      if (mounted) {
        setState(() {
          loading = false;
          error = 'تعذر التحميل: ${'$e'.replaceFirst('Exception: ', '')}';
        });
      }
    }
  }

  Future<void> openCat(String id) async {
    setState(() {
      catId = id;
      search.clear();
      loading = true;
    });
    try {
      final l = await Api.streams(acc, tab, id);
      if (mounted) {
        setState(() {
          allItems = l;
          items = l;
          loading = false;
        });
      }
    } catch (e) {
      if (mounted) setState(() => loading = false);
    }
  }

  void filter(String q) {
    final t = q.trim().toLowerCase();
    setState(() => items = t.isEmpty ? allItems : allItems.where((e) => e.name.toLowerCase().contains(t)).toList());
  }

  Future<void> open(Item it, List<Item> list) async {
    if (it.kind == Kind.series) {
      await Sync.pull(acc);
      if (!mounted) return;
      await showDialog(context: context, builder: (_) => EpisodesDialog(account: acc, series: it));
      if (tab == -2) openTab(tabIdx);
      return;
    }
    final playable = list.where((e) => e.kind == it.kind).toList();
    final idx = playable.indexWhere((e) => e.key == it.key);
    await Navigator.of(context).push(MaterialPageRoute(
        builder: (_) => PlayerScreen(account: acc, list: playable, index: idx < 0 ? 0 : idx)));
    if (tab < 0) openTab(tabIdx);
    syncNow();
  }

  void settings() {
    showDialog(
      context: context,
      builder: (c) => SimpleDialog(title: const Text('⚙ الإعدادات'), children: [
        SimpleDialogOption(
          child: Text('📡 صيغة البث المباشر: ${Store.liveExt}  (اضغط للتبديل)'),
          onPressed: () {
            Store.liveExt = Store.liveExt == 'ts' ? 'm3u8' : 'ts';
            Navigator.pop(c);
            settings();
          },
        ),
        SimpleDialogOption(
          child: const Text('⬆ التحقق من التحديثات'),
          onPressed: () {
            Navigator.pop(c);
            Updater.check(context, manual: true);
          },
        ),
        SimpleDialogOption(
          child: const Text('🔄 تحديث القوائم من السيرفر'),
          onPressed: () {
            Navigator.pop(c);
            Api.clearCache();
            openTab(tabIdx);
          },
        ),
        SimpleDialogOption(child: Text('ℹ رقم النسخة: $kBuild'), onPressed: () => Navigator.pop(c)),
      ]),
    );
  }

  void logout() {
    Store.account = null;
    Navigator.of(context).pushReplacement(MaterialPageRoute(builder: (_) => const LoginScreen()));
  }

  @override
  Widget build(BuildContext context) {
    final grid = tab == Kind.movie || tab == Kind.series;
    return Scaffold(
      body: Column(children: [
        Container(
          padding: const EdgeInsets.fromLTRB(20, 14, 20, 10),
          child: Row(children: [
            const Text('OS PLAYER', style: TextStyle(fontSize: 26, fontWeight: FontWeight.bold, color: kGold)),
            const SizedBox(width: 20),
            Expanded(child: Text(info, style: const TextStyle(color: Colors.white60), overflow: TextOverflow.ellipsis)),
            IconButton(tooltip: 'الإعدادات', onPressed: settings, icon: const Icon(Icons.settings)),
            TextButton.icon(onPressed: logout, icon: const Icon(Icons.logout), label: const Text('خروج')),
          ]),
        ),
        Expanded(
          child: Row(children: [
            NavigationRail(
              backgroundColor: kBg,
              selectedIndex: tabIdx,
              labelType: NavigationRailLabelType.all,
              onDestinationSelected: openTab,
              destinations: [
                for (final t in tabs) NavigationRailDestination(icon: Icon(t.$3), label: Text(t.$2)),
              ],
            ),
            if (cats.isNotEmpty)
              Container(
                width: 250,
                color: kCard,
                child: ListView.builder(
                  itemCount: cats.length,
                  itemBuilder: (_, i) {
                    final c = cats[i];
                    final sel = c.id == catId;
                    return ListTile(
                      dense: true,
                      selected: sel,
                      selectedTileColor: kGold.withOpacity(.15),
                      title: Text(c.name, maxLines: 1, overflow: TextOverflow.ellipsis),
                      onTap: () => openCat(c.id),
                    );
                  },
                ),
              ),
            Expanded(
              child: Column(children: [
                Padding(
                  padding: const EdgeInsets.all(12),
                  child: TextField(
                    controller: search,
                    onChanged: filter,
                    decoration: InputDecoration(prefixIcon: const Icon(Icons.search), hintText: 'بحث (${allItems.length})'),
                  ),
                ),
                Expanded(child: _body(grid)),
              ]),
            ),
          ]),
        ),
      ]),
    );
  }

  Widget _body(bool grid) {
    if (loading) return const Center(child: CircularProgressIndicator());
    if (error.isNotEmpty) {
      return Center(
          child: Column(mainAxisSize: MainAxisSize.min, children: [
        Text(error),
        const SizedBox(height: 10),
        FilledButton(onPressed: () => openTab(tabIdx), child: const Text('إعادة المحاولة')),
      ]));
    }
    if (items.isEmpty) return const Center(child: Text('ما فيه شي هنا', style: TextStyle(color: Colors.white54)));
    if (grid) {
      return GridView.builder(
        padding: const EdgeInsets.all(12),
        gridDelegate: const SliverGridDelegateWithMaxCrossAxisExtent(maxCrossAxisExtent: 170, childAspectRatio: .58, crossAxisSpacing: 12, mainAxisSpacing: 12),
        itemCount: items.length,
        itemBuilder: (_, i) => _poster(items[i]),
      );
    }
    return ListView.builder(
      itemCount: items.length,
      itemExtent: 60,
      itemBuilder: (_, i) {
        final it = items[i];
        return ListTile(
          leading: SizedBox(width: 56, height: 40, child: _img(it.icon, BoxFit.contain)),
          title: Text(it.name, maxLines: 1, overflow: TextOverflow.ellipsis),
          trailing: IconButton(
            icon: Icon(Store.isFav(acc, it) ? Icons.star : Icons.star_border, color: kGold),
            onPressed: () => setState(() => Store.toggleFav(acc, it)),
          ),
          onTap: () => open(it, items),
        );
      },
    );
  }

  Widget _poster(Item it) => InkWell(
        borderRadius: BorderRadius.circular(10),
        onTap: () => open(it, items),
        onLongPress: () => setState(() => Store.toggleFav(acc, it)),
        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Expanded(
            child: ClipRRect(
              borderRadius: BorderRadius.circular(10),
              child: Stack(fit: StackFit.expand, children: [
                Container(color: kCard, child: _img(it.icon, BoxFit.cover)),
                if (Store.isFav(acc, it)) const Positioned(top: 6, left: 6, child: Icon(Icons.star, color: kGold, size: 20)),
              ]),
            ),
          ),
          const SizedBox(height: 6),
          Text(it.name, maxLines: 2, overflow: TextOverflow.ellipsis, style: const TextStyle(fontSize: 13)),
        ]),
      );

  Widget _img(String? url, BoxFit fit) {
    if (url == null || url.isEmpty || !url.startsWith('http')) {
      return const Icon(Icons.tv, color: Colors.white24);
    }
    return Image.network(url, fit: fit, errorBuilder: (_, __, ___) => const Icon(Icons.tv, color: Colors.white24));
  }
}

class EpisodesDialog extends StatefulWidget {
  final Account account;
  final Item series;
  const EpisodesDialog({super.key, required this.account, required this.series});
  @override
  State<EpisodesDialog> createState() => _EpisodesDialogState();
}

class _EpisodesDialogState extends State<EpisodesDialog> {
  List<Item>? eps;
  String err = '';
  String season = '';

  @override
  void initState() {
    super.initState();
    Api.episodes(widget.account, widget.series).then((l) {
      if (mounted) {
        setState(() {
          eps = l;
          if (l.isNotEmpty) season = l.first.cat ?? '';
          final last = Store.lastEp(widget.account, widget.series.id);
          for (final e in l) {
            if (e.id == last) season = e.cat ?? season;
          }
        });
      }
    }).catchError((e) {
      if (mounted) setState(() => err = 'تعذر تحميل الحلقات');
    });
  }

  void _play(List<Item> all, int i) {
    final nav = Navigator.of(context);
    nav.pop();
    Store.addRecent(widget.account, widget.series);
    Sync.recent(widget.series);
    nav.push(MaterialPageRoute(
        builder: (_) =>
            PlayerScreen(account: widget.account, list: all, index: i, track: false, seriesId: widget.series.id)));
  }

  @override
  Widget build(BuildContext context) {
    final list = eps ?? [];
    final seasons = <String>[];
    for (final e in list) {
      if (!seasons.contains(e.cat)) seasons.add(e.cat ?? '');
    }
    final shown = list.where((e) => e.cat == season).toList();
    final lastId = Store.lastEp(widget.account, widget.series.id);
    final lastIdx = list.indexWhere((e) => e.id == lastId);
    return AlertDialog(
      title: Text(widget.series.name),
      content: SizedBox(
        width: 560,
        height: 480,
        child: eps == null
            ? Center(child: err.isEmpty ? const CircularProgressIndicator() : Text(err))
            : Column(children: [
                if (lastIdx >= 0)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: FilledButton.icon(
                      onPressed: () => _play(list, lastIdx),
                      icon: const Icon(Icons.play_arrow, color: Colors.black),
                      label: Text('تكملة: ${list[lastIdx].name}',
                          style: const TextStyle(color: Colors.black), overflow: TextOverflow.ellipsis),
                    ),
                  ),
                if (seasons.length > 1)
                  SizedBox(
                    height: 44,
                    child: ListView(scrollDirection: Axis.horizontal, children: [
                      for (final s in seasons)
                        Padding(
                          padding: const EdgeInsets.only(left: 8),
                          child: ChoiceChip(label: Text('الموسم $s'), selected: s == season, onSelected: (_) => setState(() => season = s)),
                        ),
                    ]),
                  ),
                Expanded(
                  child: ListView.builder(
                    itemCount: shown.length,
                    itemBuilder: (_, i) {
                      final e = shown[i];
                      final pos = Store.getPos(widget.account, e), dur = Store.getDur(widget.account, e);
                      final done = dur > 0 && pos >= dur - 60;
                      return ListTile(
                        selected: e.id == lastId,
                        selectedTileColor: kGold.withOpacity(.12),
                        leading: Icon(done ? Icons.check_circle : Icons.play_circle_outline, color: kGold),
                        title: Text(e.name),
                        subtitle: dur > 0 && pos > 10
                            ? LinearProgressIndicator(value: (pos / dur).clamp(0.0, 1.0), color: kGold)
                            : null,
                        onTap: () => _play(list, list.indexOf(e)),
                      );
                    },
                  ),
                ),
              ]),
      ),
    );
  }
}
