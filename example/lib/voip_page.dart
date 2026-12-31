import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:telephony_kit/telephony_kit.dart';

final _voip = TelephonyKit.instance.voip;

/// Shows the app's own VoIP calls in the system call screen. This demo has no
/// server and no sound: it plays the other side itself.
class VoipPage extends StatefulWidget {
  const VoipPage({super.key});

  @override
  State<VoipPage> createState() => _VoipPageState();
}

class _VoipPageState extends State<VoipPage> with WidgetsBindingObserver {
  final _address = TextEditingController(text: '+15550001234');
  final _log = <String>[];
  late final StreamSubscription<VoipEvent> _events;
  bool _enabled = false;
  int _nextId = 1;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _events = _voip.events.listen(_onEvent);
    _enabled = _isEnabled();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _events.cancel();
    _address.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // Back from the calling account settings.
    if (state == AppLifecycleState.resumed) {
      setState(() => _enabled = _isEnabled());
    }
  }

  bool _isEnabled() {
    try {
      return _voip.isAccountEnabled();
    } on TelephonyException {
      return false;
    }
  }

  void _onEvent(VoipEvent event) {
    final text = switch (event) {
      VoipCallAdded(isIncoming: true) => 'The phone rings',
      VoipCallAdded() => 'Calling',
      VoipCallAnswered() => 'You answered',
      VoipCallStateChanged(:final state) => 'State: ${state.name}',
      VoipCallEnded(:final reason) => 'Ended: ${reason.name}',
      VoipDigitPressed(:final digit) => 'Key: $digit',
      VoipMuteChanged(:final isMuted) => isMuted ? 'Muted' : 'Not muted',
      VoipAudioRouteChanged(:final route) => 'Sound: ${route.name}',
      VoipCallRefused() => 'Android refused the call',
    };
    setState(() => _log.insert(0, '${event.callId}: $text'));
    switch (event) {
      case VoipCallAnswered():
        // A real app connects the sound here first.
        _voip.call(event.callId)?.setActive();
      case VoipCallAdded(isIncoming: false):
        // A real app calls its server. Here the other side answers after 3 s.
        Future.delayed(
          const Duration(seconds: 3),
          () => _voip.call(event.callId)?.setActive(),
        );
      default:
    }
  }

  void _run(void Function() action) {
    try {
      action();
    } on TelephonyException catch (e) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text(e.message)));
    }
    setState(() => _enabled = _isEnabled());
  }

  String _newId() => 'demo-${_nextId++}';

  Future<void> _ringLater() async {
    // Time to lock the phone or open another app.
    await Future<void>.delayed(const Duration(seconds: 5));
    if (!mounted) return;
    _run(
      () => _voip.reportIncomingCall(
        callId: _newId(),
        address: _address.text,
        name: 'VoIP demo',
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final calls = _voip.calls;
    return Scaffold(
      appBar: AppBar(title: const Text('VoIP calls')),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          const Text(
            'Calls from this page appear in the phone\'s call screen. There '
            'is no sound: a real app adds it, for example with WebRTC.',
          ),
          const SizedBox(height: 16),
          ListTile(
            contentPadding: EdgeInsets.zero,
            leading: Icon(_enabled ? Icons.check_circle : Icons.error_outline),
            title: Text(
              _enabled ? 'Calling account is on' : 'Calling account is off',
            ),
            subtitle: _enabled
                ? null
                : const Text('Add it, then turn on "telephony_kit VoIP".'),
          ),
          if (!_enabled)
            FilledButton(
              onPressed: () => _run(() {
                _voip.registerAccount(label: 'telephony_kit VoIP');
                if (!_voip.openAccountSettings()) {
                  throw TelephonyException(
                    'Open Settings and search for "Calling accounts".',
                  );
                }
              }),
              child: const Text('Add the account and open settings'),
            )
          else
            TextButton(
              onPressed: () => _run(_voip.unregisterAccount),
              child: const Text('Remove the account'),
            ),
          const SizedBox(height: 16),
          TextField(
            controller: _address,
            decoration: const InputDecoration(
              labelText: 'Number or SIP address',
              border: OutlineInputBorder(),
            ),
          ),
          const SizedBox(height: 16),
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: [
              FilledButton.tonal(
                onPressed: _enabled ? _ringLater : null,
                child: const Text('Ring in 5 seconds'),
              ),
              FilledButton.tonal(
                onPressed: _enabled
                    ? () => _run(
                        () => _voip.startCall(
                          callId: _newId(),
                          address: _address.text,
                          name: 'VoIP demo',
                        ),
                      )
                    : null,
                child: const Text('Call'),
              ),
            ],
          ),
          for (final c in calls)
            ListTile(
              contentPadding: EdgeInsets.zero,
              title: Text('${c.name.isEmpty ? c.address : c.name} (${c.id})'),
              subtitle: Text(c.state.name),
              trailing: TextButton(
                onPressed: () => _run(c.end),
                child: const Text('Other side hangs up'),
              ),
            ),
          const Divider(height: 32),
          for (final line in _log.take(30)) Text(line),
        ],
      ),
    );
  }
}
