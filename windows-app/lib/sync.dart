import 'dart:async';
import 'dart:convert';
import 'package:crypto/crypto.dart';
import 'package:http/http.dart' as http;
import 'api.dart';
import 'store.dart';

/// مزامنة المشاهدة بين الجوال والشاشة واللاب توب (نفس الاشتراك = نفس البيانات)
class Sync {
  static const _base = 'https://os-player-sync.oos88744.workers.dev/v1/';
  static final Map<String, (String, int)> _pending = {};

  static String uid(Account a) {
    final src = a.isM3u ? a.host : '${a.host.toLowerCase()}|${a.user}';
    return sha256.convert(utf8.encode(src)).toString().substring(0, 32);
  }

  static void _q(String k, Map<String, dynamic> v) => _pending[k] = (jsonEncode(v), DateTime.now().millisecondsSinceEpoch);

  static void pos(Item it, int pos, int dur, bool done) => _q('p:${it.key}', {'pos': pos, 'dur': dur, 'done': done});
  static void lastEp(String seriesId, String epKey) => _q('l:$seriesId', {'ep': epKey});
  static void recent(Item it) => _q('r:${it.key}', {'n': it.name, 'i': it.icon ?? '', 'e': it.ext ?? ''});

  static Future<void> flush(Account a) async {
    if (_pending.isEmpty) return;
    final snap = Map.of(_pending);
    try {
      final body = jsonEncode({
        'items': [for (final e in snap.entries) {'k': e.key, 'v': e.value.$1, 't': e.value.$2}]
      });
      final r = await http
          .post(Uri.parse(_base + uid(a)), headers: {'content-type': 'application/json'}, body: body)
          .timeout(const Duration(seconds: 15));
      if (r.statusCode == 200) {
        snap.forEach((k, v) {
          if (_pending[k]?.$2 == v.$2) _pending.remove(k);
        });
      }
    } catch (_) {}
  }

  /// يرجع true لو جات بيانات جديدة من الأجهزة الثانية
  static Future<bool> pull(Account a) async {
    var changed = false;
    try {
      final id = uid(a);
      final since = Store.p.getInt('syncSince|$id') ?? 0;
      final r = await http.get(Uri.parse('$_base$id?since=$since')).timeout(const Duration(seconds: 15));
      if (r.statusCode != 200) return false;
      final o = jsonDecode(r.body) as Map;
      final items = (o['items'] as List?) ?? [];
      final recents = <(int, Item)>[];
      for (final it in items) {
        final k = '${it['k']}';
        if (_pending.containsKey(k)) continue;
        Map v;
        try {
          v = jsonDecode('${it['v']}') as Map;
        } catch (_) {
          continue;
        }
        final t = (it['t'] as num?)?.toInt() ?? 0;
        if (k.startsWith('p:')) {
          final key = k.substring(2);
          final pos = (v['pos'] as num?)?.toInt() ?? 0, dur = (v['dur'] as num?)?.toInt() ?? 0;
          if (v['done'] == true) {
            Store.setPosKey(a, key, dur > 0 ? dur : 1, dur > 0 ? dur : 1);
          } else {
            Store.setPosKey(a, key, pos, dur);
          }
        } else if (k.startsWith('l:')) {
          Store.setLastEp(a, k.substring(2), '${v['ep'] ?? ''}'.split(':').last);
        } else if (k.startsWith('r:')) {
          final parts = k.substring(2).split(':');
          if (parts.length < 2) continue;
          final kind = int.tryParse(parts[0]);
          if (kind == null) continue;
          final i = '${v['i'] ?? ''}', e = '${v['e'] ?? ''}';
          recents.add((t, Item(kind, parts.sublist(1).join(':'), '${v['n'] ?? ''}', icon: i.isEmpty ? null : i, ext: e.isEmpty ? null : e)));
        }
        changed = true;
      }
      recents.sort((x, y) => x.$1.compareTo(y.$1));
      for (final r in recents) {
        Store.addRecent(a, r.$2);
      }
      Store.p.setInt('syncSince|$id', (o['now'] as num?)?.toInt() ?? since);
    } catch (_) {}
    return changed;
  }
}
