/*
 * ============================================================================
 * QBLE 双灯固件（试验版：D2=LED0, D3=LED1 + 0x10~0x13 顺序命令）
 * ============================================================================
 * 回退单灯：烧录 ../qble_single_led/qble_single_led.ino
 * App 回退：见 MainActivity.java 顶部与 activity_main.xml 中 [双灯新增] 注释
 * ============================================================================
 */

#include <bluefruit.h>

// ========== 连接 & 广播 ==========
static uint16_t g_conn = 0;
static volatile bool g_shouldAdv = true;

// ========== GATT ==========
BLEService        ledService("19B10000-E8F2-537E-4F6C-D104768A1214");
BLECharacteristic ledChar("19B10001-E8F2-537E-4F6C-D104768A1214");

// ========== 2 路灯：index 0 = 地理第 1 盏，index 1 = 地理第 2 盏 ==========
const int ledPins[] = { D2, D3 };
const int LED_COUNT = sizeof(ledPins) / sizeof(ledPins[0]);

// ========== 流水命令（与 App 一致）==========
static const uint8_t CMD_ALL_ON       = 0x01;
static const uint8_t CMD_ALL_OFF      = 0x00;
static const uint8_t CMD_SEQ_FWD_ON   = 0x10;
static const uint8_t CMD_SEQ_REV_ON   = 0x11;
static const uint8_t CMD_SEQ_FWD_OFF  = 0x12;
static const uint8_t CMD_SEQ_REV_OFF  = 0x13;

enum SeqMode {
  SEQ_NONE = 0,
  SEQ_FWD_ON,
  SEQ_REV_ON,
  SEQ_FWD_OFF,
  SEQ_REV_OFF
};

static SeqMode g_seq = SEQ_NONE;
static int g_seqStep = 0;
static uint32_t g_seqNextMs = 0;
static const uint16_t SEQ_STEP_MS = 400;

void setBrightness(int index, uint8_t percent) {
  if (index < 0 || index >= LED_COUNT) return;
  if (percent > 100) percent = 100;
  uint8_t duty = (uint8_t)(255 * (percent / 100.0f));
  analogWrite(ledPins[index], 255 - duty); // active-low
}

void setAllBrightness(uint8_t percent) {
  for (int i = 0; i < LED_COUNT; i++) setBrightness(i, percent);
}

void comm_on()  { g_shouldAdv = true; }

void comm_off() {
  g_shouldAdv = false;
  Bluefruit.Advertising.stop();
  if (g_conn) Bluefruit.disconnect(g_conn);
}

void go_sleep() {
  comm_off();
  sd_power_system_off();
}

void startSequence(SeqMode mode) {
  g_seq = mode;
  g_seqStep = 0;
  g_seqNextMs = millis();

  if (mode == SEQ_FWD_ON || mode == SEQ_REV_ON) {
    setAllBrightness(0);
  } else {
    setAllBrightness(100);
  }
}

void apply_mode(char m) {
  switch (m) {
    case 'A': setAllBrightness(100); comm_off(); break;
    case 'B': setAllBrightness(50);  comm_off(); break;
    case 'C': setAllBrightness(10);  comm_off(); break;
    case 'D':
      for (int i = 0; i < LED_COUNT; i++) {
        analogWrite(ledPins[i], 255);
        pinMode(ledPins[i], OUTPUT);
        digitalWrite(ledPins[i], HIGH);
      }
      delay(5);
      go_sleep();
      break;
    case 'E': setAllBrightness(100); comm_on();  break;
    case 'F': setAllBrightness(50);  comm_on();  break;
    default: break;
  }
}

void runSequenceStep() {
  if (g_seq == SEQ_NONE) return;
  if (millis() < g_seqNextMs) return;

  switch (g_seq) {
    case SEQ_FWD_ON:
      setBrightness(g_seqStep, 100);
      break;
    case SEQ_REV_ON:
      setBrightness(LED_COUNT - 1 - g_seqStep, 100);
      break;
    case SEQ_FWD_OFF:
      setBrightness(g_seqStep, 0);
      break;
    case SEQ_REV_OFF:
      setBrightness(LED_COUNT - 1 - g_seqStep, 0);
      break;
    default:
      break;
  }

  g_seqStep++;
  if (g_seqStep >= LED_COUNT) {
    g_seq = SEQ_NONE;
    return;
  }
  g_seqNextMs = millis() + SEQ_STEP_MS;
}

void led_write_callback(uint16_t conn_hdl, BLECharacteristic*, uint8_t* data, uint16_t len) {
  if (!len) return;
  g_conn = conn_hdl;

  uint8_t b = data[0];

  if (b == CMD_ALL_ON)  { setAllBrightness(100); g_shouldAdv = true; return; }
  if (b == CMD_ALL_OFF) { setAllBrightness(0);   g_shouldAdv = true; return; }

  if (b == CMD_SEQ_FWD_ON)  { g_shouldAdv = true; startSequence(SEQ_FWD_ON);  return; }
  if (b == CMD_SEQ_REV_ON)  { g_shouldAdv = true; startSequence(SEQ_REV_ON);  return; }
  if (b == CMD_SEQ_FWD_OFF) { g_shouldAdv = true; startSequence(SEQ_FWD_OFF); return; }
  if (b == CMD_SEQ_REV_OFF) { g_shouldAdv = true; startSequence(SEQ_REV_OFF); return; }

  if (b >= 'A' && b <= 'F') {
    apply_mode((char)b);
  }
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
  analogWriteResolution(8);
  for (int i = 0; i < LED_COUNT; i++) {
    pinMode(ledPins[i], OUTPUT);
  }
  setAllBrightness(0);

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
  runSequenceStep();
}
