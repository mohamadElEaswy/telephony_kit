import 'dart:async';

import 'package:flutter/services.dart';
import 'package:image_picker/image_picker.dart';
import 'package:material_ui/material_ui.dart';
import 'package:telephony_kit/telephony_kit.dart';

final _telephony = TelephonyKit.instance;

/// Conversations, search, compose, and becoming the default SMS app.
class MessagesPage extends StatefulWidget {
  const MessagesPage({super.key, this.request});

  /// An sms: link or a tapped notification that opened the app.
  final SmsRequest? request;

  @override
  State<MessagesPage> createState() => _MessagesPageState();
}

class _MessagesPageState extends State<MessagesPage>
    with WidgetsBindingObserver {
  String _query = '';
  StreamSubscription<void>? _changes;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    if (_telephony.hasPermission(TelephonyPermission.readSms)) {
      _changes = _telephony.messageChanges.listen((_) {
        if (mounted) setState(() {});
      });
    }
    final request = widget.request;
    if (request != null) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (request.fromNotification && request.recipients.isNotEmpty) {
          _open(request.recipients.first);
        } else {
          _compose(to: request.recipients.join(', '), text: request.body);
        }
      });
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _changes?.cancel();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // Back from the "default SMS app" prompt.
    if (state == AppLifecycleState.resumed && mounted) setState(() {});
  }

  void _open(String address) => Navigator.of(context).push(
    MaterialPageRoute<void>(builder: (_) => ConversationPage(address: address)),
  );

  Future<void> _compose({String to = '', String text = ''}) async {
    final toField = TextEditingController(text: to);
    final body = TextEditingController(text: text);
    final send = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('New message'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            TextField(
              controller: toField,
              decoration: const InputDecoration(labelText: 'To'),
              keyboardType: TextInputType.phone,
              inputFormatters: [PhoneNumberInputFormatter()],
            ),
            TextField(
              controller: body,
              decoration: const InputDecoration(labelText: 'Message'),
              maxLines: 4,
              minLines: 1,
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('Send'),
          ),
        ],
      ),
    );
    if (send != true || toField.text.trim().isEmpty || body.text.isEmpty) {
      return;
    }
    if (!mounted) return;
    final messenger = ScaffoldMessenger.of(context);
    for (final to in toField.text.split(',')) {
      if (to.trim().isEmpty) continue;
      try {
        await _telephony.sendSms(to.trim(), body.text);
      } on TelephonyException catch (e) {
        messenger.showSnackBar(SnackBar(content: Text(e.message)));
      }
    }
    if (mounted) setState(() {});
  }

  Widget _defaultAppBanner() {
    if (_telephony.isDefaultSmsApp) return const SizedBox.shrink();
    return MaterialBanner(
      content: const Text(
        'Make this the default SMS app to receive, delete and mark messages.',
      ),
      actions: [
        TextButton(
          onPressed: _telephony.requestDefaultSmsApp,
          child: const Text('Set default'),
        ),
      ],
    );
  }

  Widget _threads() {
    final threads = _telephony.getSmsThreads(messageLimit: 500, mmsLimit: 50);
    if (threads.isEmpty) return const Center(child: Text('No messages.'));
    return ListView.builder(
      itemCount: threads.length,
      itemBuilder: (context, i) {
        final t = threads[i];
        final unread = t.unreadCount > 0;
        return ListTile(
          leading: CircleAvatar(child: Text('${t.messageCount}')),
          title: Text(
            _telephony.lookupNumberName(t.address),
            style: TextStyle(fontWeight: unread ? FontWeight.bold : null),
          ),
          subtitle: Text(
            t.snippet.isEmpty ? 'Picture or file' : t.snippet,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
          ),
          trailing: Text(_telephony.timeFormatter.relative(t.lastDate)),
          // A group MMS opens with its first person.
          onTap: () => _open(t.address.split(', ').first),
        );
      },
    );
  }

  Widget _search() {
    final messages = _telephony.searchSms(query: _query, limit: 200);
    if (messages.isEmpty) return const Center(child: Text('No messages.'));
    return ListView.builder(
      itemCount: messages.length,
      itemBuilder: (context, i) {
        final m = messages[i];
        return ListTile(
          leading: Icon(
            m.type == SmsType.sent ? Icons.call_made : Icons.call_received,
          ),
          title: Text(m.address),
          subtitle: Text(m.body, maxLines: 2, overflow: TextOverflow.ellipsis),
          onTap: () => _open(m.address),
        );
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    Widget body;
    if (!_telephony.hasPermission(TelephonyPermission.readSms)) {
      body = const Center(
        child: Text('Grant the SMS permission to read messages.'),
      );
    } else {
      try {
        body = _query.isEmpty ? _threads() : _search();
      } on TelephonyException catch (e) {
        body = Center(child: Text(e.message));
      }
    }
    return Scaffold(
      appBar: AppBar(title: const Text('Messages')),
      floatingActionButton: FloatingActionButton(
        onPressed: _compose,
        child: const Icon(Icons.edit),
      ),
      body: Column(
        children: [
          _defaultAppBanner(),
          Padding(
            padding: const EdgeInsets.all(16),
            child: SearchBar(
              hintText: 'Search messages',
              leading: const Icon(Icons.search),
              onChanged: (q) => setState(() => _query = q),
            ),
          ),
          Expanded(child: body),
        ],
      ),
    );
  }
}

/// One conversation with a reply box. Opening it marks it read and clears
/// its notification.
class ConversationPage extends StatefulWidget {
  const ConversationPage({super.key, required this.address});

  final String address;

  @override
  State<ConversationPage> createState() => _ConversationPageState();
}

class _ConversationPageState extends State<ConversationPage> {
  final _reply = TextEditingController();
  StreamSubscription<void>? _changes;
  bool _sending = false;
  MmsAttachment? _attachment;

  @override
  void initState() {
    super.initState();
    _changes = _telephony.messageChanges.listen((_) {
      if (!mounted) return;
      setState(() {
        // While the app is in the background new messages stay unread.
        if (WidgetsBinding.instance.lifecycleState ==
            AppLifecycleState.resumed) {
          _markRead();
        }
      });
    });
    _telephony.clearSmsNotification(widget.address);
    _markRead();
  }

  @override
  void dispose() {
    _changes?.cancel();
    _reply.dispose();
    super.dispose();
  }

  bool _sameAddress(String address) =>
      address == widget.address ||
      _telephony.isSamePhoneNumber(address, widget.address);

  /// SMS and MMS with this person, oldest first.
  List<_Message> _messages() {
    final messages = [
      for (final m in _telephony.searchSms(query: widget.address, limit: 300))
        if (_sameAddress(m.address)) _Message.sms(m),
      for (final m in _telephony.getMmsMessages(limit: 100))
        if (m.addresses.any(_sameAddress)) _Message.mms(m),
    ];
    return messages..sort((a, b) => a.date.compareTo(b.date));
  }

  void _markRead() {
    if (!_telephony.isDefaultSmsApp) return;
    final threads = {
      for (final m in _messages())
        if (!m.isRead) m.threadId,
    };
    for (final id in threads) {
      _telephony.markSmsThreadRead(id);
    }
  }

  Future<void> _pickPicture() async {
    final picture = await ImagePicker().pickImage(source: ImageSource.gallery);
    if (picture == null) return;
    final attachment = MmsAttachment(
      contentType: picture.mimeType ?? _typeOf(picture.name),
      name: picture.name,
      data: await picture.readAsBytes(),
    );
    if (mounted) setState(() => _attachment = attachment);
  }

  static String _typeOf(String name) =>
      switch (name.split('.').last.toLowerCase()) {
        'png' => 'image/png',
        'gif' => 'image/gif',
        'webp' => 'image/webp',
        _ => 'image/jpeg',
      };

  Future<void> _send() async {
    final text = _reply.text;
    final attachment = _attachment;
    if ((text.isEmpty && attachment == null) || _sending) return;
    setState(() => _sending = true);
    try {
      if (attachment == null) {
        await _telephony.sendSms(widget.address, text);
      } else {
        await _telephony.sendMms(
          [widget.address],
          text: text,
          attachments: [attachment],
        );
      }
      _reply.clear();
      _attachment = null;
    } on TelephonyException catch (e) {
      _showError(e);
    }
    if (mounted) setState(() => _sending = false);
  }

  Future<void> _download(MmsMessage message) async {
    try {
      await _telephony.downloadMms(message.id);
    } on TelephonyException catch (e) {
      _showError(e);
    }
    if (mounted) setState(() {});
  }

  void _showError(TelephonyException e) {
    if (!mounted) return;
    ScaffoldMessenger.of(
      context,
    ).showSnackBar(SnackBar(content: Text(e.message)));
  }

  @override
  Widget build(BuildContext context) {
    final messages = _messages();
    final scheme = Theme.of(context).colorScheme;
    return Scaffold(
      appBar: AppBar(title: Text(_telephony.lookupNumberName(widget.address))),
      body: Column(
        children: [
          Expanded(
            child: ListView.builder(
              reverse: true,
              itemCount: messages.length,
              itemBuilder: (context, i) {
                final m = messages[messages.length - 1 - i];
                final mine = m.type != SmsType.inbox;
                return Align(
                  key: ValueKey(m.mms?.id ?? '${m.date} ${m.body}'),
                  alignment: mine
                      ? Alignment.centerRight
                      : Alignment.centerLeft,
                  child: Container(
                    margin: const EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 4,
                    ),
                    padding: const EdgeInsets.all(12),
                    constraints: const BoxConstraints(maxWidth: 300),
                    decoration: BoxDecoration(
                      color: mine
                          ? scheme.primaryContainer
                          : scheme.surfaceContainerHighest,
                      borderRadius: BorderRadius.circular(16),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        if (m.mms case final mms?)
                          _MmsContent(
                            message: mms,
                            onDownload: () => _download(mms),
                          ),
                        if (m.body.isNotEmpty) SelectableText(m.body),
                        if (extractOneTimeCode(m.body) case final code?)
                          TextButton.icon(
                            onPressed: () =>
                                Clipboard.setData(ClipboardData(text: code)),
                            icon: const Icon(Icons.copy_rounded, size: 16),
                            label: Text('Copy code $code'),
                          ),
                        const SizedBox(height: 4),
                        Text(
                          [
                            _telephony.timeFormatter.dateTime(m.date),
                            if (m.type == SmsType.failed) 'Not sent',
                            if (m.type == SmsType.outbox) 'Sending…',
                          ].join(' · '),
                          style: Theme.of(context).textTheme.bodySmall,
                        ),
                      ],
                    ),
                  ),
                );
              },
            ),
          ),
          if (_attachment case final attachment?)
            ListTile(
              leading: Image.memory(attachment.data, width: 48, height: 48),
              title: Text(attachment.name),
              subtitle: const Text('Sent as MMS'),
              trailing: IconButton(
                onPressed: () => setState(() => _attachment = null),
                icon: const Icon(Icons.close),
              ),
            ),
          SafeArea(
            child: Padding(
              padding: const EdgeInsets.all(8),
              child: Row(
                children: [
                  IconButton(
                    onPressed: _sending ? null : _pickPicture,
                    icon: const Icon(Icons.add_photo_alternate_outlined),
                    tooltip: 'Add a picture',
                  ),
                  Expanded(
                    child: TextField(
                      controller: _reply,
                      minLines: 1,
                      maxLines: 4,
                      decoration: const InputDecoration(
                        hintText: 'Message',
                        border: OutlineInputBorder(),
                      ),
                    ),
                  ),
                  IconButton(
                    onPressed: _sending ? null : _send,
                    icon: _sending
                        ? const SizedBox.square(
                            dimension: 20,
                            child: CircularProgressIndicator(strokeWidth: 2),
                          )
                        : const Icon(Icons.send),
                  ),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// An SMS or an MMS in a conversation.
class _Message {
  _Message.sms(SmsMessage m)
    : mms = null,
      body = m.body,
      date = m.date,
      type = m.type,
      isRead = m.isRead,
      threadId = m.threadId;

  _Message.mms(MmsMessage m)
    : mms = m,
      body = m.text,
      date = m.date,
      type = m.type,
      isRead = m.isRead,
      threadId = m.threadId;

  final MmsMessage? mms;
  final String body;
  final DateTime date;
  final SmsType type;
  final bool isRead;
  final String threadId;
}

/// The subject, pictures and files of an MMS, or a download button.
class _MmsContent extends StatefulWidget {
  const _MmsContent({required this.message, required this.onDownload});

  final MmsMessage message;
  final VoidCallback onDownload;

  @override
  State<_MmsContent> createState() => _MmsContentState();
}

class _MmsContentState extends State<_MmsContent> {
  // Read once, not on every rebuild.
  late final _pictures = {
    for (final p in widget.message.parts)
      if (p.isImage) p.id: _telephony.getMmsPartData(p.id),
  };

  @override
  Widget build(BuildContext context) {
    final m = widget.message;
    if (!m.isDownloaded) {
      return TextButton.icon(
        onPressed: widget.onDownload,
        icon: const Icon(Icons.download),
        label: Text('Download MMS (${(m.size / 1024).ceil()} KB)'),
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (m.subject.isNotEmpty)
          Text(m.subject, style: Theme.of(context).textTheme.titleSmall),
        for (final p in m.parts)
          if (_pictures[p.id] case final data?)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 4),
              child: Image.memory(
                data,
                errorBuilder: (_, _, _) => Text('Picture: ${p.name}'),
              ),
            )
          else if (!p.isText)
            Text('File: ${p.name.isEmpty ? p.contentType : p.name}'),
      ],
    );
  }
}

extension on TelephonyKit {
  /// The contact name for [address], or the number formatted.
  String lookupNumberName(String address) {
    try {
      final name = lookupNumber(address)?.displayName ?? '';
      if (name.isNotEmpty) return name;
      return formatPhoneNumber(address);
    } on TelephonyException {
      return address;
    }
  }
}
