import 'package:flutter/material.dart';
import '../data/duplicate_api_service.dart';
import '../../../core/files/uploaded_photo_view.dart';

class ConfirmedReportsScreen extends StatefulWidget {
  const ConfirmedReportsScreen({super.key});
  @override
  State<ConfirmedReportsScreen> createState() => _ConfirmedState();
}

class _ConfirmedState extends State<ConfirmedReportsScreen> {
  final api = DuplicateApiService();
  int page = 0;
  late Future<dynamic> rows = api.call('/api/reports/confirmed');
  void refresh() =>
      setState(() => rows = api.call('/api/reports/confirmed?page=$page'));
  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(
      title: const Text('Đã xác nhận'),
      actions: [
        IconButton(onPressed: refresh, icon: const Icon(Icons.refresh)),
      ],
    ),
    body: FutureBuilder<dynamic>(
      future: rows,
      builder: (c, s) {
        if (s.hasError) {
          return Center(child: Text('Chưa tải được danh sách: ${s.error}'));
        }
        if (!s.hasData) return const Center(child: CircularProgressIndicator());
        final items = s.data as List;
        return ListView(
          children: [
            if (items.isEmpty)
              const ListTile(title: Text('Chưa có phản ánh trong trang này')),
            for (final r in items)
              Card(
                child: Padding(
                  padding: const EdgeInsets.all(16),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('${r['title']} — ${r['status']}'),
                      Text('${r['description']}'),
                      Text(
                        '${r['addressText'] ?? ''} (${r['latitude']}, ${r['longitude']})\n${r['createdAt']}',
                      ),
                      UploadedPhotoView(
                        fileUrl: r['beforePhotoUrl'] as String?,
                      ),
                      if (r['afterPhotoUrl'] != null)
                        UploadedPhotoView(
                          fileUrl: r['afterPhotoUrl'] as String?,
                        ),
                    ],
                  ),
                ),
              ),
            Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                TextButton(
                  onPressed: page == 0
                      ? null
                      : () {
                          page--;
                          refresh();
                        },
                  child: const Text('Trang trước'),
                ),
                TextButton(
                  onPressed: items.length < 50
                      ? null
                      : () {
                          page++;
                          refresh();
                        },
                  child: const Text('Trang sau'),
                ),
              ],
            ),
          ],
        );
      },
    ),
  );
}
