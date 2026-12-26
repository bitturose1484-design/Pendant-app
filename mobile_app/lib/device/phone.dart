import 'package:flutter/services.dart';
import 'bridge.dart';

const phone = MethodChannel('dev.ssdkm/phone');

class UsbTransport implements Transport {
  UsbTransport._(this.deviceId);
  @override
  final String deviceId;

  static Future<UsbTransport> open() async =>
      UsbTransport._((await phone.invokeMethod<String>('usb.open'))!);

  @override
  Future<String> exchange(String wire) async {
    final request = decodeFrame(wire);
    if (!const {'status.get', 'ping'}.contains(request['type']) ||
        request['ack'] != 'request') {
      throw StateError('Read-only port');
    }
    return (await phone.invokeMethod<String>('usb.exchange', wire))!;
  }

  @override
  Future<void> close() => phone.invokeMethod<void>('usb.close');
}
