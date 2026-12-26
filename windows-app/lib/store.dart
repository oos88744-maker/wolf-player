import 'dart:convert';
import 'package:shared_preferences/shared_preferences.dart';
import 'api.dart';

class Store {
  static late SharedPreferences p;
  static Future<void> init() async => p = await SharedPreferences.getInstance();

  static Account? get account {
    final s = p.getString('acc');
    return s == null ? null : Account.fromJson(jsonDecode(s));
  }

  static set account(Account? a) =>
      a == null ? p.remove('acc') : p.setString('acc', jsonEncode(a.toJson()));

  static List<Account> get saved =>
      (p.getStringList('saved') ?? []).map((e) => Account.fromJson(jsonDecode(e))).toList();

  static void addSaved(Account a) {
    final l = saved.where((e) => e.key != a.key).toList()..insert(0, a);
    p.setStringList('saved', l.map((e) => jsonEncode(e.toJson())).toList());
  }

  static void removeSaved(Account a) {
    final l = saved.where((e) => e.key != a.key).toList();
    p.setStringList('saved', l.map((e) => jsonEncode(e.toJson())).toList());
  }

  static String _fk(Account a) => 'fav|${a.key}';
  static List<Item> favs(Account a) =>
      (p.getStringList(_fk(a)) ?? []).map((e) => Item.fromJson(jsonDecode(e))).toList();
  static bool isFav(Account a, Item it) => favs(a).any((e) => e.key == it.key);
  static void toggleFav(Account a, Item it) {
    final l = favs(a);
    if (l.any((e) => e.key == it.key)) {
      l.removeWhere((e) => e.key == it.key);
    } else {
      l.insert(0, it);
    }
    p.setStringList(_fk(a), l.map((e) => jsonEncode(e.toJson())).toList());
  }

  static String _rk(Account a) => 'recent|${a.key}';
  static List<Item> recent(Account a) =>
      (p.getStringList(_rk(a)) ?? []).map((e) => Item.fromJson(jsonDecode(e))).toList();
  static void addRecent(Account a, Item it) {
    final l = recent(a)..removeWhere((e) => e.key == it.key);
    l.insert(0, it);
    p.setStringList(_rk(a), l.take(60).map((e) => jsonEncode(e.toJson())).toList());
  }

  static String get audioLang => p.getString('audioLang') ?? '';
  static set audioLang(String v) => p.setString('audioLang', v);

  static String get subLang => p.getString('subLang') ?? '';
  static set subLang(String v) => p.setString('subLang', v);

  static String get liveExt => p.getString('liveExt') ?? 'ts';
  static set liveExt(String v) => p.setString('liveExt', v);

  static double get volume => p.getDouble('vol') ?? 100;
  static set volume(double v) => p.setDouble('vol', v);

  /// صوتيات المعلقين: [اسم, رابط]
  static List<List<String>> get comms => (p.getStringList('comms') ?? [])
      .map((e) => (jsonDecode(e) as List).map((x) => '$x').toList())
      .toList();
  static set comms(List<List<String>> v) => p.setStringList('comms', v.map(jsonEncode).toList());

  /// مكان التوقف بالثواني (للأفلام والحلقات)
  static int getPos(Account a, Item it) => p.getInt('pos|${a.key}|${it.key}') ?? 0;
  static int getDur(Account a, Item it) => p.getInt('dur|${a.key}|${it.key}') ?? 0;
  static void setPos(Account a, Item it, int pos, int dur) => setPosKey(a, it.key, pos, dur);
  static void setPosKey(Account a, String key, int pos, int dur) {
    p.setInt('pos|${a.key}|$key', pos);
    if (dur > 0) p.setInt('dur|${a.key}|$key', dur);
  }

  /// آخر حلقة اتفرجت عليها في المسلسل
  static String lastEp(Account a, String seriesId) => p.getString('lastEp|${a.key}|$seriesId') ?? '';
  static void setLastEp(Account a, String seriesId, String epId) => p.setString('lastEp|${a.key}|$seriesId', epId);

  static int get lastUpdateCheck => p.getInt('upd') ?? 0;
  static set lastUpdateCheck(int v) => p.setInt('upd', v);
}
