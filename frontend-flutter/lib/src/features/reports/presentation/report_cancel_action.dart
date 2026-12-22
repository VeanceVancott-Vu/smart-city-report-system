import 'package:flutter/material.dart';
import '../domain/report.dart';
import '../data/report_api_service.dart';

class ReportCancelAction extends StatefulWidget {
  const ReportCancelAction({
    super.key,
    required this.report,
    required this.service,
    required this.onChanged,
  });
  final Report report;
  final ReportApiService service;
  final VoidCallback onChanged;
  @override
  State<ReportCancelAction> createState() => _ReportCancelActionState();
}

class _ReportCancelActionState extends State<ReportCancelAction> {
  bool _busy = false;
  Future<void> _cancel() async {
    var draftReason = '';
    final vi = Localizations.localeOf(context).languageCode == 'vi';
    final reason = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(vi ? 'Hủy báo cáo?' : 'Cancel report?'),
        content: TextField(
          onChanged: (value) => draftReason = value,
          maxLength: 2000,
          decoration: InputDecoration(
            labelText: vi ? 'Lý do (không bắt buộc)' : 'Reason (optional)',
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: Text(vi ? 'Quay lại' : 'Back'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, draftReason),
            child: Text(vi ? 'Hủy báo cáo' : 'Cancel report'),
          ),
        ],
      ),
    );
    if (reason == null || !mounted) return;
    setState(() => _busy = true);
    try {
      await widget.service.cancelReport(widget.report.id, reason: reason);
      if (mounted) widget.onChanged();
    } catch (error) {
      if (mounted) {
        ScaffoldMessenger.of(
          context,
        ).showSnackBar(SnackBar(content: Text('$error')));
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => widget.report.canCancel
      ? IconButton(
          onPressed: _busy ? null : _cancel,
          icon: const Icon(Icons.cancel_outlined),
          tooltip: Localizations.localeOf(context).languageCode == 'vi'
              ? 'Hủy báo cáo'
              : 'Cancel report',
        )
      : const SizedBox.shrink();
}

class ReportCancellationInfo extends StatelessWidget {
  const ReportCancellationInfo({super.key, required this.report});
  final Report report;
  @override
  Widget build(BuildContext context) => report.status != ReportStatus.cancelled
      ? const SizedBox.shrink()
      : Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(report.cancelledAt?.toLocal().toString() ?? ''),
                if (report.cancelReason != null) Text(report.cancelReason!),
              ],
            ),
          ),
        );
}
