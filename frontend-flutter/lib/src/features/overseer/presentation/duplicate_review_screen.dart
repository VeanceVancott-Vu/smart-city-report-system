import 'package:flutter/material.dart';
import '../../reports/data/duplicate_api_service.dart';
import '../../reports/data/report_api_service.dart';
import '../../reports/domain/report.dart';
import '../../tasks/data/task_api_service.dart';
import '../../../core/files/uploaded_photo_view.dart';
import '../../../core/routing/app_routes.dart';

class DuplicateReviewScreen extends StatefulWidget {
  const DuplicateReviewScreen({
    super.key,
    required this.reports,
    required this.tasks,
  });
  final ReportApiService reports;
  final TaskApiService tasks;
  @override
  State<DuplicateReviewScreen> createState() => _ReviewState();
}

class _ReviewState extends State<DuplicateReviewScreen> {
  final api = DuplicateApiService();
  int page = 0;
  late Future<dynamic> rows = api.call('/api/reports/duplicate-relations');
  void refresh() => setState(
    () => rows = api.call('/api/reports/duplicate-relations?page=$page'),
  );
  Future<void> record() async {
    try {
      final reports = await widget.reports.fetchReports();
      if (!mounted) return;
      final selected = <String>{};
      final ids = await showDialog<List<String>>(
        context: context,
        builder: (c) => StatefulBuilder(
          builder: (c, update) => AlertDialog(
            title: const Text('Chọn hai phản ánh để đối chiếu'),
            content: SizedBox(
              width: 500,
              child: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    for (final r in reports)
                      CheckboxListTile(
                        title: Text('${r.title} · ${r.status.wireName}'),
                        value: selected.contains(r.id),
                        onChanged: (v) => update(() {
                          if (v == true && selected.length < 2) {
                            selected.add(r.id);
                          } else {
                            selected.remove(r.id);
                          }
                        }),
                      ),
                  ],
                ),
              ),
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(c),
                child: const Text('Quay lại'),
              ),
              FilledButton(
                onPressed: selected.length == 2
                    ? () => Navigator.pop(c, selected.toList())
                    : null,
                child: const Text('Đối chiếu'),
              ),
            ],
          ),
        ),
      );
      if (ids == null) return;
      final detail = await api.call(
        '/api/reports/duplicate-relations',
        body: {'reportId': ids[0], 'candidateId': ids[1]},
      );
      if (mounted) await open(Map<String, dynamic>.from(detail['relation']));
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(
          context,
        ).showSnackBar(SnackBar(content: Text('$e')));
      }
    }
  }

  Future<void> open(Map<String, dynamic> row) async {
    try {
      final detail = await api.call(
        '/api/reports/duplicate-relations/${row['id']}',
      );
      final a = await widget.reports.fetchReport(row['reportId'] as String);
      final b = await widget.reports.fetchReport(row['candidateId'] as String);
      if (!mounted) return;
      await Navigator.of(context).push(
        MaterialPageRoute<void>(
          builder: (_) => _Comparison(
            api: api,
            tasks: widget.tasks,
            detail: Map<String, dynamic>.from(detail),
            a: a,
            b: b,
          ),
        ),
      );
      if (mounted) refresh();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(
          context,
        ).showSnackBar(SnackBar(content: Text('$e')));
      }
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(
      title: const Text('Đối chiếu phản ánh'),
      actions: [
        IconButton(
          onPressed: record,
          tooltip: 'Thêm đối chiếu / tái diễn',
          icon: const Icon(Icons.add),
        ),
        IconButton(onPressed: refresh, icon: const Icon(Icons.refresh)),
      ],
    ),
    body: FutureBuilder<dynamic>(
      future: rows,
      builder: (c, s) {
        if (s.hasError) {
          return Center(child: Text('Không tải được: ${s.error}'));
        }
        if (!s.hasData) return const Center(child: CircularProgressIndicator());
        final items = s.data as List;
        return ListView(
          children: [
            if (items.isEmpty)
              const ListTile(title: Text('Không có hồ sơ trong trang này')),
            for (final r in items)
              ListTile(
                title: Text('${r['decision']}'),
                subtitle: Text('${r['reportId']} ↔ ${r['candidateId']}'),
                onTap: () => open(Map<String, dynamic>.from(r)),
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

class _Comparison extends StatefulWidget {
  const _Comparison({
    required this.api,
    required this.tasks,
    required this.detail,
    required this.a,
    required this.b,
  });
  final DuplicateApiService api;
  final TaskApiService tasks;
  final Map<String, dynamic> detail;
  final Report a, b;
  @override
  State<_Comparison> createState() => _ComparisonState();
}

class _ComparisonState extends State<_Comparison> {
  final reason = TextEditingController();
  String decision = 'SAME_INCIDENT';
  bool busy = false;
  late Map<String, dynamic> detail = widget.detail;
  String linkResult = 'Chưa thực hiện liên kết Task.';
  @override
  void dispose() {
    reason.dispose();
    super.dispose();
  }

  Future<void> save() async {
    if (reason.text.trim().isEmpty) return;
    setState(() => busy = true);
    try {
      final data = await widget.api.call(
        '/api/reports/duplicate-relations/${detail['relation']['id']}/decisions',
        body: {
          'expectedRevision': detail['relation']['revision'],
          'decision': decision,
          'reason': reason.text.trim(),
        },
      );
      if (mounted) setState(() => detail = Map<String, dynamic>.from(data));
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(
          context,
        ).showSnackBar(SnackBar(content: Text('$e — tải lại hồ sơ.')));
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> link() async {
    setState(() => busy = true);
    try {
      final tasks = await widget.tasks.fetchTasks();
      if (!mounted) return;
      final chosen = await showDialog<String>(
        context: context,
        builder: (c) => SimpleDialog(
          title: const Text('Chọn Task phù hợp'),
          children: [
            for (final t in tasks.where(
              (t) => [
                'NEW',
                'ASSIGNED',
                'IN_PROGRESS',
              ].contains(t.status.wireName),
            ))
              SimpleDialogOption(
                onPressed: () => Navigator.pop(c, t.id),
                child: Text('${t.title} · ${t.status.wireName}'),
              ),
          ],
        ),
      );
      if (chosen == null) return;
      final t = tasks.firstWhere((t) => t.id == chosen);
      await widget.api.call(
        '/api/tasks/$chosen/reports',
        body: {
          'reportIds': [widget.a.id, widget.b.id],
          'expectedMembershipRevision': t.membershipRevision,
        },
      );
      if (mounted) {
        setState(
          () => linkResult =
              'Đã liên kết vào ${t.title}. Staff cần tải lại phạm vi công việc.',
        );
      }
    } catch (e) {
      if (mounted) {
        setState(
          () => linkResult =
              'Chưa liên kết: $e. Giữ Report để kiểm tra/xử lý bổ sung.',
        );
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('So sánh và quyết định')),
    body: ListView(
      padding: const EdgeInsets.all(16),
      children: [
        for (final r in [widget.a, widget.b])
          Card(
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(r.title),
                  Text(r.description),
                  Text(
                    '${r.addressText ?? '${r.latitude}, ${r.longitude}'} · ${r.status.wireName} · ${r.createdAt}',
                  ),
                  UploadedPhotoView(fileUrl: r.beforePhotoUrl),
                ],
              ),
            ),
          ),
        Text('Kết luận hiện tại: ${detail['relation']['decision']}'),
        const Text(
          'Gợi ý AI là dữ liệu tham khảo; kết luận không tự liên kết Task.',
        ),
        if (detail['relation']['aiEvidence'] is Map) ...[
          if (detail['relation']['aiEvidence']['model'] != null)
            Text(
              'Model: ${detail['relation']['aiEvidence']['model']} · ${detail['relation']['aiEvidence']['promptVersion'] ?? ''}',
            ),
          for (final match
              in (detail['relation']['aiEvidence']['matches'] as List? ?? []))
            Text('${match['reason']}'),
        ],
        for (final check in (detail['checks'] as List? ?? []))
          Text(
            'Kiểm tra: ${check['status']} · ${check['checkedAt']}${check['truncated'] == true ? ' · danh sách ứng viên đã giới hạn' : ''}',
          ),
        DropdownButton<String>(
          value: decision,
          isExpanded: true,
          items: const [
            DropdownMenuItem(value: 'SAME_INCIDENT', child: Text('Cùng sự cố')),
            DropdownMenuItem(
              value: 'DIFFERENT_INCIDENT',
              child: Text('Khác sự cố'),
            ),
            DropdownMenuItem(value: 'RECURRENCE', child: Text('Tái diễn')),
            DropdownMenuItem(
              value: 'GROUPED_WORK',
              child: Text('Nhiều sự cố xử lý chung'),
            ),
          ],
          onChanged: busy ? null : (v) => setState(() => decision = v!),
        ),
        TextField(
          controller: reason,
          decoration: const InputDecoration(labelText: 'Lý do quyết định'),
          maxLength: 2000,
        ),
        FilledButton(
          onPressed: busy ? null : save,
          child: const Text('Lưu kết luận'),
        ),
        Text(linkResult),
        OutlinedButton(
          onPressed: busy ? null : link,
          child: const Text('Liên kết vào Task hiện có'),
        ),
        OutlinedButton(
          onPressed:
              busy ||
                  ![
                    widget.a,
                    widget.b,
                  ].any((report) => report.status == ReportStatus.submitted)
              ? null
              : () => Navigator.of(context).pushNamed(
                  AppRoutes.overseerCreateTask,
                  arguments: [widget.a, widget.b]
                      .where(
                        (report) => report.status == ReportStatus.submitted,
                      )
                      .map((report) => report.id)
                      .toList(),
                ),
          child: const Text('Tạo Task bằng luồng hiện có'),
        ),
        const Text('Lịch sử quyết định'),
        for (final h in detail['history'] as List)
          Text(
            '${h['decision']} · ${h['actorId']} · ${h['decidedAt']}\n${h['reason']}',
          ),
      ],
    ),
  );
}
