/*
 * ============================================================================
 * QBLE 双灯固件 · 2 脚双色 LED 版
 * ============================================================================
 * 接线（每颗双色 LED 占 2 个 GPIO，不再接 3V3）：
 *   LED0（地理第 1 盏）：一脚 D2，另一脚 D4
 *   LED1（地理第 2 盏）：一脚 D3，另一脚 D5
 *
 * 正序开 (0x10)：依次亮 LED0→LED1，均为「方向 A」
 * 反序开 (0x11)：依次亮 LED1→LED0，均为「方向 B」（另一色）
 * 正序关 (0x12)：保持当前亮度/颜色，先灭 LED0 再灭 LED1
 * 反序关 (0x13)：保持当前亮度/颜色，先灭 LED1 再灭 LED0
 * 全开/全关/A~F：两灯同用方向 A（与以前亮度语义一致）
 *
 * 若 A/B 颜色反了：对调某颗 LED 的两根线，或交换 ledPinA/ledPinB 定义。
 *
 * 回退旧接法（3V3→LED→D2/D3）：见本文件末尾 [旧版·3V3 单脚] 注释块，
 *   或烧录 ../qble_single_led/qble_single_led.ino
 * App 无需改；仍用正序开/反序开按钮。
 * ============================================================================
 */

#include <bluefruit.h>

static uint16_t g_conn = 0;
static volatile bool g_shouldAdv = true;

BLEService        ledService("19B10000-E8F2-537E-4F6C-D104768A1214");
BLECharacteristic ledChar("19B10001-E8F2-537E-4F6C-D104768A1214");

// 每颗 2 脚双色 LED：pinA / pinB 之间换向 = 换色
const int ledPinA[] = { D2, D3 };  // LED0, LED1
const int ledPinB[] = { D4, D5 };
const int LED_COUNT = sizeof(ledPinA) / sizeof(ledPinA[0]);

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
static const uint16_t SEQ_ON_STEP_MS  = 400;  // 顺序「开」每步间隔
static const uint16_t SEQ_OFF_STEP_MS = 700;  // 顺序「关」稍慢，便于看出先后

// 停止 loop() 里未跑完的顺序，避免「全关」后又被下一帧点亮
void cancelSequence() {
  g_seq = SEQ_NONE;
  g_seqStep = 0;
}

// 彻底熄灭一颗灯（释放 D2/D3/D4/D5 上的 PWM）
void setLedOff(int index) {
  if (index < 0 || index >= LED_COUNT) return;
  int pinA = ledPinA[index];
  int pinB = ledPinB[index];
  pinMode(pinA, OUTPUT);
  pinMode(pinB, OUTPUT);
  analogWrite(pinA, 255);
  analogWrite(pinB, 255);
  digitalWrite(pinA, HIGH);
  digitalWrite(pinB, HIGH);
}

// reverse=false → 方向 A；reverse=true → 方向 B（另一色）
void setLedBrightness(int index, uint8_t percent, bool reverse) {
  if (index < 0 || index >= LED_COUNT) return;

  int pinA = ledPinA[index];
  int pinB = ledPinB[index];

  if (percent == 0) {
    setLedOff(index);
    return;
  }

  if (percent > 100) percent = 100;
  uint8_t duty = (uint8_t)(255 * (percent / 100.0f));

  pinMode(pinA, OUTPUT);
  pinMode(pinB, OUTPUT);

  if (!reverse) {
    // 方向 A：B 高，A 拉低（PWM 调亮度）
    digitalWrite(pinB, HIGH);
    analogWrite(pinA, 255 - duty);
  } else {
    // 方向 B：A 高，B 拉低
    digitalWrite(pinA, HIGH);
    analogWrite(pinB, 255 - duty);
  }
}

void setAllBrightness(uint8_t percent, bool reverse) {
  for (int i = 0; i < LED_COUNT; i++) {
    setLedBrightness(i, percent, reverse);
  }
}

void setAllOff() {
  cancelSequence();
  for (int i = 0; i < LED_COUNT; i++) {
    setLedOff(i);
  }
}

void comm_on()  { g_shouldAdv = true; }

void comm_off() {
  g_shouldAdv = false;
  Bluefruit.Advertising.stop();
  if (g_conn) Bluefruit.disconnect(g_conn);
}

void go_sleep() {
  comm_off();
  setAllOff();
  delay(5);
  sd_power_system_off();
}

void startSequence(SeqMode mode) {
  cancelSequence();
  if (mode == SEQ_FWD_ON || mode == SEQ_REV_ON) {
    for (int i = 0; i < LED_COUNT; i++) setLedOff(i);
  }
  // 顺序「关」不先 setAllBrightness：从当前亮灯状态依次灭，避免两灯先一起被改成同色
  g_seq = mode;
  g_seqStep = 0;
  g_seqNextMs = millis();
}

void apply_mode(char m) {
  cancelSequence();
  switch (m) {
    case 'A': setAllBrightness(100, false); comm_off(); break;
    case 'B': setAllBrightness(50,  false); comm_off(); break;
    case 'C': setAllBrightness(10,  false); comm_off(); break;
    case 'D': go_sleep(); break;
    case 'E': setAllBrightness(100, false); comm_on();  break;
    case 'F': setAllBrightness(50,  false); comm_on();  break;
    default: break;
  }
}

void runSequenceStep() {
  if (g_seq == SEQ_NONE) return;
  if (millis() < g_seqNextMs) return;

  switch (g_seq) {
    case SEQ_FWD_ON:
      setLedBrightness(g_seqStep, 100, false);  // 正序 + 方向 A
      break;
    case SEQ_REV_ON:
      setLedBrightness(LED_COUNT - 1 - g_seqStep, 100, true);  // 反序 + 方向 B
      break;
    case SEQ_FWD_OFF:
      setLedBrightness(g_seqStep, 0, false);
      break;
    case SEQ_REV_OFF:
      setLedBrightness(LED_COUNT - 1 - g_seqStep, 0, true);
      break;
    default:
      break;
  }

  g_seqStep++;
  if (g_seqStep >= LED_COUNT) {
    g_seq = SEQ_NONE;
    return;
  }
  uint16_t delayMs = (g_seq == SEQ_FWD_OFF || g_seq == SEQ_REV_OFF)
      ? SEQ_OFF_STEP_MS : SEQ_ON_STEP_MS;
  g_seqNextMs = millis() + delayMs;
}

void led_write_callback(uint16_t conn_hdl, BLECharacteristic*, uint8_t* data, uint16_t len) {
  if (!len) return;
  g_conn = conn_hdl;

  uint8_t b = data[0];

  if (b == CMD_ALL_ON)  { cancelSequence(); setAllBrightness(100, false); g_shouldAdv = true; return; }
  if (b == CMD_ALL_OFF) { setAllOff(); g_shouldAdv = true; return; }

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
  setAllOff();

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

/*
 * ============================================================================
 * [旧版·3V3 单脚接法] 仅 D2/D3 各接 LED 一脚，另一脚接 3V3（无法软件换色）
 * 若需恢复，用 git/备份替换本文件，或见历史版本 ledPins[] = { D2, D3 }。
 * ============================================================================
 */
