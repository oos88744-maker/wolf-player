import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:media_kit/media_kit.dart';
import 'api.dart';
import 'home.dart';
import 'store.dart';

const kGold = Color(0xFFDDA84A);
const kBg = Color(0xFF0B0D12);
const kCard = Color(0xFF151922);

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  MediaKit.ensureInitialized();
  await Store.init();
  runApp(const OsApp());
}

class OsApp extends StatelessWidget {
  const OsApp({super.key});

  @override
  Widget build(BuildContext context) {
    final scheme = ColorScheme.fromSeed(seedColor: kGold, brightness: Brightness.dark, primary: kGold, surface: kCard);
    return MaterialApp(
      title: 'OS Player',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        colorScheme: scheme,
        scaffoldBackgroundColor: kBg,
        useMaterial3: true,
        fontFamily: 'Segoe UI',
        inputDecorationTheme: InputDecorationTheme(
          filled: true,
          fillColor: kCard,
          border: OutlineInputBorder(borderRadius: BorderRadius.circular(12), borderSide: BorderSide.none),
        ),
      ),
      builder: (c, child) => Directionality(textDirection: TextDirection.rtl, child: child!),
      home: Store.account == null ? const LoginScreen() : HomeScreen(account: Store.account!),
    );
  }
}

class LoginScreen extends StatefulWidget {
  const LoginScreen({super.key});
  @override
  State<LoginScreen> createState() => _LoginScreenState();
}

class _LoginScreenState extends State<LoginScreen> {
  final host = TextEditingController(), user = TextEditingController(), pass = TextEditingController();
  String msg = '';
  bool busy = false;

  Future<void> paste() async {
    final t = (await Clipboard.getData('text/plain'))?.text?.trim() ?? '';
    if (t.isEmpty) {
      setState(() => msg = 'الحافظة فاضية');
      return;
    }
    final a = Api.fromLink(t);
    if (a != null) {
      host.text = a.host;
      user.text = a.user;
      pass.text = a.pass;
    } else {
      host.text = t;
      user.clear();
      pass.clear();
    }
    login();
  }

  Future<void> login([Account? given]) async {
    final raw = host.text.trim(), u = user.text.trim(), p = pass.text.trim();
    Account a;
    if (given != null) {
      a = given;
    } else if (Api.fromLink(raw) != null) {
      a = Api.fromLink(raw)!;
    } else if (u.isEmpty && p.isEmpty && Api.looksLikePlaylist(raw)) {
      a = Account(Api.normUrl(raw), '', '', 'm3u');
    } else {
      a = Account(Api.normHost(raw), u, p);
      if (a.host.isEmpty || u.isEmpty || p.isEmpty) {
        setState(() => msg = 'عبّ كل الخانات أو الصق رابط M3U');
        return;
      }
    }
    setState(() {
      busy = true;
      msg = a.isM3u ? 'جاري تحميل القائمة...' : 'جاري التحقق من الاشتراك...';
    });
    try {
      await Api.login(a);
      Store.account = a;
      Store.addSaved(a);
      if (!mounted) return;
      Navigator.of(context).pushReplacement(MaterialPageRoute(builder: (_) => HomeScreen(account: a)));
    } catch (e) {
      setState(() {
        busy = false;
        msg = '$e'.replaceFirst('Exception: ', '');
      });
    }
  }

  void savedDialog() {
    final list = Store.saved;
    if (list.isEmpty) {
      setState(() => msg = 'ما فيه حسابات محفوظة');
      return;
    }
    showDialog(
      context: context,
      builder: (c) => SimpleDialog(
        title: const Text('الحسابات المحفوظة'),
        children: [
          for (final a in list)
            ListTile(
              title: Text(a.label, textDirection: TextDirection.ltr),
              trailing: IconButton(
                icon: const Icon(Icons.delete_outline),
                onPressed: () {
                  Store.removeSaved(a);
                  Navigator.pop(c);
                  savedDialog();
                },
              ),
              onTap: () {
                Navigator.pop(c);
                login(a);
              },
            ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: Center(
        child: SizedBox(
          width: 460,
          child: ListView(shrinkWrap: true, padding: const EdgeInsets.all(24), children: [
            const Text('OS PLAYER',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 40, fontWeight: FontWeight.bold, color: kGold, letterSpacing: 2)),
            const SizedBox(height: 6),
            const Text('الصق رابط M3U أو اكتب بيانات الاشتراك', textAlign: TextAlign.center, style: TextStyle(color: Colors.white54)),
            const SizedBox(height: 24),
            TextField(controller: host, textDirection: TextDirection.ltr, decoration: const InputDecoration(hintText: 'الهوست أو رابط M3U')),
            const SizedBox(height: 12),
            TextField(controller: user, textDirection: TextDirection.ltr, decoration: const InputDecoration(hintText: 'اسم المستخدم')),
            const SizedBox(height: 12),
            TextField(
                controller: pass,
                textDirection: TextDirection.ltr,
                obscureText: true,
                onSubmitted: (_) => login(),
                decoration: const InputDecoration(hintText: 'كلمة المرور')),
            const SizedBox(height: 20),
            OutlinedButton.icon(onPressed: busy ? null : paste, icon: const Icon(Icons.content_paste), label: const Text('لصق رابط الاشتراك')),
            const SizedBox(height: 10),
            FilledButton(
                onPressed: busy ? null : () => login(),
                style: FilledButton.styleFrom(padding: const EdgeInsets.symmetric(vertical: 16)),
                child: const Text('دخول', style: TextStyle(fontSize: 16, color: Colors.black))),
            const SizedBox(height: 10),
            OutlinedButton(onPressed: busy ? null : savedDialog, child: const Text('الحسابات المحفوظة')),
            const SizedBox(height: 16),
            Text(msg, textAlign: TextAlign.center, style: const TextStyle(color: Colors.redAccent)),
          ]),
        ),
      ),
    );
  }
}
