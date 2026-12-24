import 'dart:convert';
import 'package:http/http.dart' as http;

class Kind {
  static const cat = 0, live = 1, movie = 2, series = 3, episode = 4;
}

class Account {
  final String host, user, pass, type;
  Account(this.host, this.user, this.pass, [this.type = 'xtream']);
  bool get isM3u => type == 'm3u';
  String get key => '$type|$host|$user';
  Map<String, dynamic> toJson() => {'host': host, 'user': user, 'pass': pass, 'type': type};
  factory Account.fromJson(Map<String, dynamic> o) =>
      Account(o['host'] ?? '', o['user'] ?? '', o['pass'] ?? '', (o['type'] ?? 'xtream').toString());
  String get label => isM3u ? 'M3U • $host' : '$user • $host';
}

class Item {
  final int kind;
  final String id, name;
  final String? icon, ext, cat;
  Item(this.kind, this.id, this.name, {this.icon, this.ext, this.cat});
  String get key => '$kind:$id';
  Map<String, dynamic> toJson() => {'k': kind, 'id': id, 'n': name, 'i': icon, 'e': ext, 'c': cat};
  factory Item.fromJson(Map<String, dynamic> o) =>
      Item(o['k'], o['id'], o['n'], icon: o['i'], ext: o['e'], cat: o['c']);
}

class Api {
  static String ua = 'VLC/3.0.20 LibVLC/3.0.20';

  static Future<String> get(String url) async {
    final r = await http.get(Uri.parse(url), headers: {'User-Agent': ua}).timeout(const Duration(seconds: 60));
    if (r.statusCode >= 400) throw Exception('السيرفر رد بـ ${r.statusCode}');
    return utf8.decode(r.bodyBytes, allowMalformed: true);
  }

  static String normHost(String raw) {
    var t = raw.trim();
    if (t.isEmpty) return t;
    if (!t.startsWith(RegExp(r'https?://', caseSensitive: false))) t = 'http://$t';
    final u = Uri.parse(t);
    return '${u.scheme}://${u.host}${u.hasPort ? ':${u.port}' : ''}';
  }

  /// رابط get.php فيه username و password
  static Account? fromLink(String text) {
    final t = text.trim();
    if (!t.contains('username=')) return null;
    try {
      final u = Uri.parse(t.startsWith('http') ? t : 'http://$t');
      final us = u.queryParameters['username'], pw = u.queryParameters['password'];
      if (us == null || pw == null || us.isEmpty) return null;
      return Account('${u.scheme}://${u.host}${u.hasPort ? ':${u.port}' : ''}', us, pw);
    } catch (_) {
      return null;
    }
  }

  static bool looksLikePlaylist(String raw) {
    final t = raw.trim();
    if (t.isEmpty || t.toLowerCase().contains('username=')) return false;
    final low = t.toLowerCase().split('?').first;
    if (low.contains('m3u')) return true;
    final u = Uri.tryParse(t.startsWith('http') ? t : 'http://$t');
    return u != null && u.path.length > 1;
  }

  static String normUrl(String raw) {
    final t = raw.trim();
    return t.toLowerCase().startsWith('http') ? t : 'https://$t';
  }

  static String _base(Account a) =>
      '${a.host}/player_api.php?username=${Uri.encodeComponent(a.user)}&password=${Uri.encodeComponent(a.pass)}';

  static Future<String> login(Account a) async {
    if (a.isM3u) {
      final n = (await M3u.load(a.host)).length;
      if (n == 0) throw Exception('القائمة فاضية أو الرابط مو قائمة M3U');
      return 'قائمة M3U • $n قناة';
    }
    final o = jsonDecode(await get(_base(a)));
    final ui = o is Map ? o['user_info'] : null;
    if (ui == null || '${ui['auth']}' != '1') throw Exception('بيانات الدخول غلط');
    final status = '${ui['status'] ?? ''}';
    final exp = int.tryParse('${ui['exp_date'] ?? ''}');
    String expTxt = 'غير محدود';
    if (exp != null && exp > 0) {
      final d = DateTime.fromMillisecondsSinceEpoch(exp * 1000);
      final left = d.difference(DateTime.now()).inDays;
      expTxt = '${d.year}-${d.month.toString().padLeft(2, '0')}-${d.day.toString().padLeft(2, '0')} (باقي $left يوم)';
    }
    return 'الحالة: $status  •  ينتهي: $expTxt  •  الأجهزة: ${ui['active_cons'] ?? 0}/${ui['max_connections'] ?? '-'}';
  }

  static final Map<String, List<Item>> _cache = {};

  static Future<List<Item>> categories(Account a, int type) async {
    if (a.isM3u) return M3u.categories(a.host, type);
    final k = '${a.key}|cats$type';
    if (_cache[k] != null) return _cache[k]!;
    final action = type == Kind.live ? 'get_live_categories' : type == Kind.movie ? 'get_vod_categories' : 'get_series_categories';
    final arr = jsonDecode(await get('${_base(a)}&action=$action'));
    final out = <Item>[Item(Kind.cat, '', 'الكل')];
    if (arr is List) {
      for (final c in arr) {
        out.add(Item(Kind.cat, '${c['category_id']}', '${c['category_name'] ?? ''}'));
      }
    }
    return _cache[k] = out;
  }

  /// كل محتوى القسم (نحمّل الكل مرة وحدة ونفلتر محلياً)
  static Future<List<Item>> all(Account a, int type) async {
    if (a.isM3u) return M3u.streams(a.host, type, '');
    final k = '${a.key}|all$type';
    if (_cache[k] != null) return _cache[k]!;
    final action = type == Kind.live ? 'get_live_streams' : type == Kind.movie ? 'get_vod_streams' : 'get_series';
    final arr = jsonDecode(await get('${_base(a)}&action=$action'));
    final out = <Item>[];
    if (arr is List) {
      for (final s in arr) {
        if (type == Kind.series) {
          out.add(Item(Kind.series, '${s['series_id']}', '${s['name'] ?? ''}',
              icon: s['cover']?.toString(), cat: '${s['category_id']}'));
        } else {
          out.add(Item(type, '${s['stream_id']}', '${s['name'] ?? ''}',
              icon: s['stream_icon']?.toString(),
              ext: type == Kind.movie ? (s['container_extension']?.toString() ?? 'mp4') : null,
              cat: '${s['category_id']}'));
        }
      }
    }
    return _cache[k] = out;
  }

  static Future<List<Item>> streams(Account a, int type, String catId) async {
    if (a.isM3u) return M3u.streams(a.host, type, catId);
    final list = await all(a, type);
    if (catId.isEmpty) return list;
    return list.where((e) => e.cat == catId).toList();
  }

  static Future<List<Item>> episodes(Account a, Item series) async {
    final o = jsonDecode(await get('${_base(a)}&action=get_series_info&series_id=${series.id}'));
    final out = <Item>[];
    final eps = o is Map ? o['episodes'] : null;
    if (eps is Map) {
      final seasons = eps.keys.map((e) => e.toString()).toList()
        ..sort((x, y) => (int.tryParse(x) ?? 0).compareTo(int.tryParse(y) ?? 0));
      for (final s in seasons) {
        final list = eps[s];
        if (list is! List) continue;
        for (final e in list) {
          final t = '${e['title'] ?? ''}';
          out.add(Item(Kind.episode, '${e['id']}', 'م$s ح${e['episode_num'] ?? ''}  $t',
              ext: e['container_extension']?.toString() ?? 'mp4', icon: series.icon, cat: s));
        }
      }
    }
    return out;
  }

  static String streamUrl(Account a, Item it, {String liveExt = 'ts'}) {
    if (a.isM3u) return it.id;
    final u = Uri.encodeComponent(a.user), p = Uri.encodeComponent(a.pass);
    switch (it.kind) {
      case Kind.live:
        return '${a.host}/live/$u/$p/${it.id}.$liveExt';
      case Kind.movie:
        return '${a.host}/movie/$u/$p/${it.id}.${it.ext ?? 'mp4'}';
      default:
        return '${a.host}/series/$u/$p/${it.id}.${it.ext ?? 'mp4'}';
    }
  }

  static void clearCache() => _cache.clear();
}

class _Entry {
  final String name, url;
  final String? logo;
  final List<String> groups;
  final int kind;
  _Entry(this.name, this.url, this.logo, this.groups, this.kind);
}

class M3u {
  static final Map<String, List<_Entry>> _cache = {};
  static final _attr = RegExp(r'([\w-]+)="([^"]*)"');

  static Future<List<_Entry>> load(String url) async {
    if (_cache[url] != null) return _cache[url]!;
    final body = await Api.get(url);
    if (!body.toUpperCase().contains('#EXTINF')) throw Exception('الرابط ما رجّع قائمة M3U');
    return _cache[url] = _parse(body);
  }

  static int _kindOf(String url) {
    final low = url.toLowerCase().split('?').first;
    if (low.contains('/series/')) return Kind.episode;
    if (low.contains('/movie/') || low.endsWith('.mp4') || low.endsWith('.mkv') || low.endsWith('.avi')) return Kind.movie;
    return Kind.live;
  }

  static List<_Entry> _parse(String body) {
    final out = <_Entry>[];
    String? name, logo;
    List<String> groups = [];
    for (final raw in const LineSplitter().convert(body)) {
      final line = raw.trim();
      if (line.isEmpty) continue;
      if (line.toUpperCase().startsWith('#EXTINF')) {
        var inQ = false, comma = -1;
        for (var i = 0; i < line.length; i++) {
          final c = line[i];
          if (c == '"') {
            inQ = !inQ;
          } else if (c == ',' && !inQ) {
            comma = i;
            break;
          }
        }
        final head = comma >= 0 ? line.substring(0, comma) : line;
        name = comma >= 0 ? line.substring(comma + 1).trim() : '';
        logo = null;
        var gr = '';
        for (final m in _attr.allMatches(head)) {
          final k = m.group(1)!.toLowerCase(), v = m.group(2)!;
          if (k == 'tvg-logo' && v.isNotEmpty) logo = v;
          if (k == 'group-title') gr = v;
          if (k == 'tvg-name' && (name ?? '').isEmpty) name = v;
        }
        groups = gr.split(';').map((e) => e.trim()).where((e) => e.isNotEmpty).toList();
      } else if (line.toUpperCase().startsWith('#EXTGRP:')) {
        if (groups.isEmpty) groups = [line.substring(8).trim()];
      } else if (!line.startsWith('#')) {
        final n = (name ?? '').isNotEmpty ? name! : line.split('/').last.split('?').first;
        out.add(_Entry(n, line, logo, groups.isEmpty ? ['بدون تصنيف'] : groups, _kindOf(line)));
        name = null;
        logo = null;
        groups = [];
      }
    }
    return out;
  }

  static bool _match(_Entry e, int type) => type == Kind.movie
      ? e.kind == Kind.movie
      : type == Kind.series
          ? e.kind == Kind.episode
          : e.kind == Kind.live;

  static Future<List<Item>> categories(String url, int type) async {
    final counts = <String, int>{};
    var total = 0;
    for (final e in await load(url)) {
      if (!_match(e, type)) continue;
      total++;
      for (final g in e.groups) {
        counts[g] = (counts[g] ?? 0) + 1;
      }
    }
    if (total == 0) return [];
    final keys = counts.keys.toList()..sort((a, b) => a.toLowerCase().compareTo(b.toLowerCase()));
    return [Item(Kind.cat, '', 'الكل ($total)'), for (final g in keys) Item(Kind.cat, g, '$g (${counts[g]})')];
  }

  static Future<List<Item>> streams(String url, int type, String group) async {
    final out = <Item>[];
    for (final e in await load(url)) {
      if (!_match(e, type)) continue;
      if (group.isNotEmpty && !e.groups.contains(group)) continue;
      out.add(Item(e.kind, e.url, e.name, icon: e.logo, cat: e.groups.first));
    }
    return out;
  }
}
