import 'dart:convert';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:http/http.dart' as http;
import 'package:path_provider/path_provider.dart';
import 'store.dart';

const int kBuild = int.fromEnvironment('BUILD', defaultValue: 0);
const String _repo = 'oos88744-maker/wolf-player';

class Updater {
  /// يدور على آخر نسخة ويندوز (win-N) ويقارنها بالنسخة الحالية
  static Future<void> check(BuildContext context, {bool manual = false}) async {
    final now = DateTime.now().millisecondsSinceEpoch;
    if (!manual && now - Store.lastUpdateCheck < 15 * 60 * 1000) return;
    Store.lastUpdateCheck = now;
    try {
      final r = await http.get(Uri.parse('https://api.github.com/repos/$_repo/releases?per_page=30'),
          headers: {'User-Agent': 'OSPlayer'}).timeout(const Duration(seconds: 20));
      final list = jsonDecode(r.body) as List;
      Map? best;
      var bestN = 0;
      for (final rel in list) {
        final tag = '${rel['tag_name']}';
        if (!tag.startsWith('win-')) continue;
        final n = int.tryParse(tag.substring(4)) ?? 0;
        if (n > bestN) {
          bestN = n;
          best = rel as Map;
        }
      }
      if (!context.mounted) return;
      if (best == null || bestN <= kBuild) {
        if (manual) _snack(context, 'عندك آخر نسخة ✔ (رقم $kBuild)');
        return;
      }
      String? url;
      for (final a in (best['assets'] as List)) {
        if ('${a['name']}'.toLowerCase().endsWith('.exe')) url = '${a['browser_download_url']}';
      }
      if (url == null) return;
      final ok = await showDialog<bool>(
        context: context,
        builder: (c) => AlertDialog(
          title: const Text('⬆ فيه تحديث جديد'),
          content: Text('النسخة $bestN جاهزة (عندك $kBuild). تبغى تحدّث الحين؟'),
          actions: [
            TextButton(onPressed: () => Navigator.pop(c, false), child: const Text('لاحقاً')),
            FilledButton(onPressed: () => Navigator.pop(c, true), child: const Text('تحديث')),
          ],
        ),
      );
      if (ok == true && context.mounted) await _download(context, url, bestN);
    } catch (e) {
      if (manual && context.mounted) _snack(context, 'تعذر التحقق من التحديثات');
    }
  }

  static Future<void> _download(BuildContext context, String url, int n) async {
    final progress = ValueNotifier<double>(0);
    showDialog(
      context: context,
      barrierDismissible: false,
      builder: (c) => AlertDialog(
        title: const Text('جاري تنزيل التحديث...'),
        content: ValueListenableBuilder<double>(
          valueListenable: progress,
          builder: (_, v, __) => Column(mainAxisSize: MainAxisSize.min, children: [
            LinearProgressIndicator(value: v > 0 ? v : null),
            const SizedBox(height: 8),
            Text('${(v * 100).toStringAsFixed(0)}%'),
          ]),
        ),
      ),
    );
    try {
      final dir = await getTemporaryDirectory();
      final f = File('${dir.path}\\OSPlayer-Setup-$n.exe');
      final req = await http.Client().send(http.Request('GET', Uri.parse(url)));
      final total = req.contentLength ?? 0;
      var got = 0;
      final sink = f.openWrite();
      await for (final chunk in req.stream) {
        sink.add(chunk);
        got += chunk.length;
        if (total > 0) progress.value = got / total;
      }
      await sink.close();
      await Process.start(f.path, ['/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART', '/CLOSEAPPLICATIONS'],
          mode: ProcessStartMode.detached);
      exit(0);
    } catch (e) {
      if (context.mounted) {
        Navigator.of(context, rootNavigator: true).pop();
        _snack(context, 'فشل تنزيل التحديث');
      }
    }
  }

  static void _snack(BuildContext c, String t) =>
      ScaffoldMessenger.of(c).showSnackBar(SnackBar(content: Text(t)));
}
