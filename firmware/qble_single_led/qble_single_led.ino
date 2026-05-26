/*
 * ============================================================================
 * QBLE 单灯固件（已知可工作版本 · 回退用）
 * ============================================================================
 * 用途：仅 D2 一颗 LED，协议 0x01/0x00 + A~F，无 0x10~0x13 流水命令。
 * 若双灯固件 (../qble_dual_led/) 不工作，在 Arduino IDE 中打开本文件烧录即可回退。
 * App 仍可使用「全开/全关」和 A~F；「正序/反序」按钮需双灯固件才有效。
 * ============================================================================
 */

#include <bluefruit.h>

static uint16_t g_conn = 0;
static volatile bool g_shouldAdv = true;

BLEService        ledService("19B10000-E8F2-537E-4F6C-D104768A1214");
BLECharacteristic ledChar("19B10001-E8F2-537E-4F6C-D104768A1214");

const int ledPin = D2;

void setBrightness(uint8_t percent) {
  if (percent > 100) percent = 100;
  uint8_t duty = (uint8_t)(255 * (percent / 100.0f));
  analogWrite(ledPin, 255 - duty); // active-low
}

void comm_on()  { g_shouldAdv = true; }

void comm_off() {
  g_shouldAdv = false;
  Bluefruit.Advertising.stop();
  if (g_conn) {
    Bluefruit.disconnect(g_conn);
  }
}

void go_sleep() {
  comm_off();
  sd_power_system_off();
}

void apply_mode(char m) {
  switch (m) {
    case 'A': setBrightness(100); comm_off(); break;
    case 'B': setBrightness(50);  comm_off(); break;
    case 'C': setBrightness(10);  comm_off(); break;
    case 'D':
      analogWrite(ledPin, 255);
      delay(5);
      pinMode(ledPin, OUTPUT);
      digitalWrite(ledPin, HIGH);
      go_sleep();
      break;
    case 'E': setBrightness(100); comm_on();  break;
    case 'F': setBrightness(50);  comm_on();  break;
    default: break;
  }
}

void led_write_callback(uint16_t conn_hdl, BLECharacteristic*, uint8_t* data, uint16_t len) {
  if (!len) return;
  g_conn = conn_hdl;

  uint8_t b = data[0];

  if (b == 0x01) { setBrightness(100); g_shouldAdv = true; return; }
  if (b == 0x00) { setBrightness(0);   g_shouldAdv = true; return; }

  apply_mode((char)b);
}

void connect_callback(uint16_t conn_handle) {
  g_conn = conn_handle;
}

void disconnect_callback(uint16_t /*conn_handle*/, uint8_t /*reason*/) {
  g_conn = 0;
  if (g_shouldAdv) {
    Bluefruit.Advertising.start(0);
  }
}

void setup() {
  pinMode(ledPin, OUTPUT);
  analogWriteResolution(8);
  setBrightness(0);

  Bluefruit.begin();
  Bluefruit.setName("QBLE");

  Bluefruit.Periph.setConnectCallback(connect_callback);
  Bluefruit.Periph.setDisconnectCallback(disconnect_callback);

  ledService.begin();
  ledChar.setProperties(CHR_PROPS_WRITE | CHR_PROPS_WRITE_WO_RESP);
  ledChar.setPermission(SECMODE_OPEN, SECMODE_OPEN);
  ledChar.setFixedLen(1);
  ledChar.setWriteCallback(led_write_callback);
  ledChar.begin();

  Bluefruit.Advertising.addService(ledService);
  Bluefruit.Advertising.addFlags(BLE_GAP_ADV_FLAGS_LE_ONLY_GENERAL_DISC_MODE);
  Bluefruit.Advertising.addTxPower();
  Bluefruit.Advertising.addName();
  Bluefruit.Advertising.restartOnDisconnect(false);
  Bluefruit.Advertising.setInterval(32, 244);
  Bluefruit.Advertising.setFastTimeout(30);

  g_shouldAdv = true;
  Bluefruit.Advertising.start(0);
}

void loop() {
  // 单灯版：无流水逻辑，loop 保持空
}
