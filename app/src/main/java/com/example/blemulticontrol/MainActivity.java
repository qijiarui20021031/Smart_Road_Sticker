 package com.example.blemulticontrol;

 import android.Manifest;
 import android.annotation.SuppressLint;
 import android.app.Activity;
 import android.bluetooth.*;
 import android.bluetooth.le.*;
 import android.content.pm.PackageManager;
 import android.os.*;
 import android.util.Log;
 import android.view.View;
 import android.widget.*;
import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import java.util.*;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;

/** 单条距离测试结果 */
class DistTestResult {
    String scenario;
    float distance;
    int rssi;
    boolean scanOk;
    boolean connectOk;
    int writeSuccess;
    static final int WRITE_TOTAL = 10;

    DistTestResult(String scenario, float distance, int rssi, boolean scanOk, boolean connectOk, int writeSuccess) {
        this.scenario = scenario;
        this.distance = distance;
        this.rssi = rssi;
        this.scanOk = scanOk;
        this.connectOk = connectOk;
        this.writeSuccess = writeSuccess;
    }

    String toCsvRow() {
        return scenario + "," + distance + "," + rssi + "," + (scanOk ? "Y" : "N") + "," + (connectOk ? "Y" : "N") + "," + writeSuccess + "/" + WRITE_TOTAL;
    }
}

public class MainActivity extends Activity {
     /*
      * ====================================================================
      * [双灯/顺序 试验改动 · 回退说明]
      * --------------------------------------------------------------------
      * 若双灯功能不工作，可回退到「单灯 + 仅全开/全关/A~F」版本：
      *
      * 1) 固件：烧录 firmware/qble_single_led/qble_single_led.ino
      * 2) 布局：activity_main.xml 中注释掉 [双灯新增] block
      * 3) 本文件：按下方各段 [旧版·单灯] 注释恢复代码（搜索关键字即可）
      * 4) strings.xml：可删除 [双灯新增] 的 5 行 string（可选）
      *
      * 下方文件中另有大段 [旧版·完整 MainActivity] 注释（约 700 行起），
      * 为更早一版扫描/连接实现，一般不必恢复，除非新版 BLE 流程也有问题。
      * ====================================================================
      */
     private static final String TAG = "BLEMultiControl";
     private static final String DEVICE_NAME = "QBLE";
     private static final UUID LED_SERVICE_UUID = UUID.fromString("19B10000-E8F2-537E-4F6C-D104768A1214");
     private static final UUID LED_CHAR_UUID = UUID.fromString("19B10001-E8F2-537E-4F6C-D104768A1214");
     private static final long SCAN_PERIOD = 5000;
     // [双灯新增] 顺序命令常量；回退时可删，onCreate 改回 (byte)0x01 / 0x00 即可
     private static final byte CMD_ALL_ON = 0x01;
     private static final byte CMD_ALL_OFF = 0x00;
     private static final byte CMD_SEQ_FWD_ON = 0x10;
     private static final byte CMD_SEQ_REV_ON = 0x11;
     private static final byte CMD_SEQ_FWD_OFF = 0x12;
     private static final byte CMD_SEQ_REV_OFF = 0x13;
     // [旧版·单灯] 无 CMD_SEQ_* 常量；全开/全关直接写 (byte)0x01 / (byte)0x00

     private BluetoothAdapter bluetoothAdapter;
     private BluetoothLeScanner scanner;
     private List<BluetoothDevice> targetDevices = new ArrayList<>();
     private int deviceIndex = 0;
     private byte commandToSend = 0x01;

     private Handler handler = new Handler(Looper.getMainLooper());

    private Button btnOn, btnOff;
    // [双灯新增] 顺序按钮；回退时删除下面 6 行及 onCreate 中对应 findViewById / 监听
    private Button btnSeqFwdOn, btnSeqRevOn, btnSeqFwdOff, btnSeqRevOff;
    private View btnA, btnB, btnC, btnD, btnE, btnF;
    // [旧版·单灯] 仅：private Button btnOn, btnOff;
    // [旧版·单灯] A~F 用 findViewById(R.id.btnA).setOnClickListener(...)，无需 btnA 字段
    private TextView tvStatus;
    private TextView tvLog;
    private Spinner spinnerScenario;
    private EditText etDistance;
    private Button btnRunDistanceTest;
    private TextView tvDistResults;
    private TextView tvDistInterpret;

    private final List<DistTestResult> distTestResults = new ArrayList<>();
    private static final long DIST_TEST_SCAN_PERIOD = 5000;

    private static final int REQ_CODE = 1001;
     private static final String[] BLE_PERMISSIONS = new String[]{
             Manifest.permission.BLUETOOTH,
             Manifest.permission.BLUETOOTH_ADMIN,
             Manifest.permission.BLUETOOTH_SCAN,
             Manifest.permission.BLUETOOTH_CONNECT,
             Manifest.permission.ACCESS_FINE_LOCATION
     };

     private boolean destroyed = false; // 标记Activity是否已销毁

     @Override
     protected void onCreate(Bundle savedInstanceState) {
         super.onCreate(savedInstanceState);
         setContentView(R.layout.activity_main);

         btnOn = findViewById(R.id.btnOn);
         btnOff = findViewById(R.id.btnOff);
         // ----- [双灯新增] 开始 -----
         btnSeqFwdOn = findViewById(R.id.btnSeqFwdOn);
         btnSeqRevOn = findViewById(R.id.btnSeqRevOn);
         btnSeqFwdOff = findViewById(R.id.btnSeqFwdOff);
         btnSeqRevOff = findViewById(R.id.btnSeqRevOff);
         btnA = findViewById(R.id.btnA);
         btnB = findViewById(R.id.btnB);
         btnC = findViewById(R.id.btnC);
         btnD = findViewById(R.id.btnD);
         btnE = findViewById(R.id.btnE);
         btnF = findViewById(R.id.btnF);
         // ----- [双灯新增] 结束 -----
         tvStatus = findViewById(R.id.tvStatus);
         tvLog = findViewById(R.id.tvLog);

         btnA.setOnClickListener(v -> startProcess((byte) 'A'));
         btnB.setOnClickListener(v -> startProcess((byte) 'B'));
         btnC.setOnClickListener(v -> startProcess((byte) 'C'));
         btnD.setOnClickListener(v -> startProcess((byte) 'D'));
         btnE.setOnClickListener(v -> startProcess((byte) 'E'));
         btnF.setOnClickListener(v -> startProcess((byte) 'F'));

        btnOn.setOnClickListener(v -> startProcess(CMD_ALL_ON));
        btnOff.setOnClickListener(v -> startProcess(CMD_ALL_OFF));
        btnSeqFwdOn.setOnClickListener(v -> startProcess(CMD_SEQ_FWD_ON));
        btnSeqRevOn.setOnClickListener(v -> startProcess(CMD_SEQ_REV_ON));
        btnSeqFwdOff.setOnClickListener(v -> startProcess(CMD_SEQ_FWD_OFF));
        btnSeqRevOff.setOnClickListener(v -> startProcess(CMD_SEQ_REV_OFF));
        // [旧版·单灯] onCreate 中 A~F：
        //   findViewById(R.id.btnA).setOnClickListener(v -> startProcess((byte) 'A')); ... 同理 B~F
        // [旧版·单灯] 全开/全关：
        //   btnOn.setOnClickListener(v -> startProcess((byte) 0x01));
        //   btnOff.setOnClickListener(v -> startProcess((byte) 0x00));

        spinnerScenario = findViewById(R.id.spinnerScenario);
        etDistance = findViewById(R.id.etDistance);
        btnRunDistanceTest = findViewById(R.id.btnRunDistanceTest);
        tvDistResults = findViewById(R.id.tvDistResults);

        ArrayAdapter<CharSequence> scenarioAdapter = ArrayAdapter.createFromResource(this, R.array.scenarios, android.R.layout.simple_spinner_item);
        scenarioAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerScenario.setAdapter(scenarioAdapter);

        btnRunDistanceTest.setOnClickListener(v -> startDistanceTest());
        tvDistInterpret = findViewById(R.id.tvDistInterpret);
        findViewById(R.id.btnExportTable).setOnClickListener(v -> exportToClipboard("table"));
        findViewById(R.id.btnExportInterpret).setOnClickListener(v -> exportToClipboard("interpret"));
        findViewById(R.id.btnExportAll).setOnClickListener(v -> exportToClipboard("all"));

        tvStatus.setText(getString(R.string.ready));
        checkAndRequestPermissions();
    }

     @Override
     protected void onDestroy() {
         destroyed = true;
         if (handler != null) {
             handler.removeCallbacksAndMessages(null);
         }
         super.onDestroy();
     }

     private boolean hasAllPermissions() {
         for (String perm : BLE_PERMISSIONS) {
             if (ActivityCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                 return false;
             }
         }
         return true;
     }

     private void checkAndRequestPermissions() {
         if (!hasAllPermissions()) {
             ActivityCompat.requestPermissions(this, BLE_PERMISSIONS, REQ_CODE);
         } else {
             initBluetooth();
         }
     }

     private void initBluetooth() {
         BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
         bluetoothAdapter = bluetoothManager.getAdapter();
         scanner = bluetoothAdapter.getBluetoothLeScanner();
         if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
             safeToast("Please turn on Bluetooth!");
             finish();
         }
     }

     // [双灯新增] 批量操作时统一禁用/启用所有控制钮；回退时删本方法，改回各处 safeSetEnabled(btnOn/btnOff)
     private void setBatchControlsEnabled(boolean enabled) {
         safeSetEnabled(btnOn, enabled);
         safeSetEnabled(btnOff, enabled);
         safeSetEnabled(btnSeqFwdOn, enabled);
         safeSetEnabled(btnSeqRevOn, enabled);
         safeSetEnabled(btnSeqFwdOff, enabled);
         safeSetEnabled(btnSeqRevOff, enabled);
         safeSetEnabled(btnA, enabled);
         safeSetEnabled(btnB, enabled);
         safeSetEnabled(btnC, enabled);
         safeSetEnabled(btnD, enabled);
         safeSetEnabled(btnE, enabled);
         safeSetEnabled(btnF, enabled);
     }
     // [旧版·单灯] 无 setBatchControlsEnabled；startProcess 里写：
     //   safeSetEnabled(btnOn, false); safeSetEnabled(btnOff, false);
     // 失败/完成处写：safeSetEnabled(btnOn, true); safeSetEnabled(btnOff, true);

     private void startProcess(byte command) {
         if (!hasAllPermissions()) {
             checkAndRequestPermissions();
             safeSetStatus(getString(R.string.permission_denied));
             return;
         }
         commandToSend = command;
         targetDevices.clear();
         deviceIndex = 0;
         setBatchControlsEnabled(false);
         // [旧版·单灯] safeSetEnabled(btnOn, false); safeSetEnabled(btnOff, false);
         safeSetStatus(getString(R.string.scanning));
         safeSetText(tvLog, "");
         appendLog("Start scanning...");
         scanDevices();
     }

     private void scanDevices() {
         if (!hasAllPermissions()) {
             checkAndRequestPermissions();
             safeSetStatus(getString(R.string.permission_denied));
             return;
         }
         ScanCallback scanCallback = new ScanCallback() {
             @Override
             public void onScanResult(int callbackType, ScanResult result) {
                 BluetoothDevice device = result.getDevice();
                 if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                     return;
                 }
                 if (DEVICE_NAME.equals(device.getName()) && !targetDevices.contains(device)) {
                     targetDevices.add(device);
                     Log.d(TAG, "Device found: " + device.getAddress());
                     appendLog("Device found: " + device.getName() + " (" + device.getAddress() + ")");
                 }
             }
             @Override
             public void onScanFailed(int errorCode) {
                 Log.e(TAG, "Scan failed: " + errorCode);
                 safeSetStatus(getString(R.string.scan_failed));
                 appendLog("Scan failed, error code: " + errorCode);
                 setBatchControlsEnabled(true);
             }
         };

         if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
             return;
         }
         scanner.startScan(scanCallback);

         handler.postDelayed(() -> {
             if (destroyed) return;
             scanner.stopScan(scanCallback);
             if (targetDevices.isEmpty()) {
                 safeSetStatus(getString(R.string.device_not_found));
                 appendLog("No QBLE device found.");
                 setBatchControlsEnabled(true);
             } else {
                 // [双灯新增] 按 MAC 排序，多块板时顺序稍稳定；回退可删 sortDevicesByAddress() 调用
                 sortDevicesByAddress();
                 // [旧版·单灯] 扫描后直接 controlNextDevice()，不排序
                 safeSetStatus(getString(R.string.found_devices, targetDevices.size()));
                 appendLog("Scan finished, " + targetDevices.size() + " device(s) found.");
                 deviceIndex = 0;
                 controlNextDevice();
             }
         }, SCAN_PERIOD);
     }

     // [双灯新增] 按蓝牙 MAC 排序；单灯回退时可整段删除
     private void sortDevicesByAddress() {
         Collections.sort(targetDevices, (a, b) -> {
             if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                 return 0;
             }
             return a.getAddress().compareToIgnoreCase(b.getAddress());
         });
     }

     private void controlNextDevice() {
         if (destroyed) return;
         if (deviceIndex >= targetDevices.size()) {
             safeSetStatus(getString(R.string.all_done));
             appendLog("All operations completed!");
             setBatchControlsEnabled(true);
             return;
         }

         BluetoothDevice device = targetDevices.get(deviceIndex);
         safeSetStatus("Controlling device " + (deviceIndex + 1) + " of " + targetDevices.size());
         appendLog("Connecting: " + device.getAddress());

         if (!hasAllPermissions() ||
                 ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
             appendLog("No Bluetooth connect permission, aborting.");
             setBatchControlsEnabled(true);
             return;
         }

         BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
             BluetoothGatt mGatt;

             @SuppressLint("MissingPermission")
             @Override
             public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                 if (destroyed) return;
                 appendLog("onConnectionStateChange: status=" + status + ", newState=" + newState);
                 if (newState == BluetoothProfile.STATE_CONNECTED) {
                     appendLog("Ready to log connected.");
                     try {
                         String addr = gatt.getDevice() != null ? gatt.getDevice().getAddress() : "null";
                         appendLog("Connected: " + addr);
                     } catch (Exception e) {
                         appendLog("Connected: address error: " + e.getMessage());
                     }
                     appendLog("Logged connected.");

                     boolean discover = gatt.discoverServices();
                     appendLog("Called discoverServices(), returned: " + discover);
                 } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                     appendLog("Disconnected: " + gatt.getDevice().getAddress());
                     try { gatt.close(); } catch (Exception e) {}
                     handler.postDelayed(() -> {
                         if (!destroyed) {
                             deviceIndex++;
                             controlNextDevice();
                         }
                     }, 300); // 可适当缩短等待
                 }
             }

             @Override
             public void onServicesDiscovered(BluetoothGatt gatt, int status) {
                 if (destroyed) return;
                 appendLog("onServicesDiscovered: status=" + status + ", device: " + gatt.getDevice().getAddress());
                 BluetoothGattService service = gatt.getService(LED_SERVICE_UUID);
                 if (service == null) {
                     appendLog("Service not found, UUID wrong?");
                     safeSetStatus("Service not found, skipping this device");
                     setBatchControlsEnabled(true);
                     if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                         // TODO: Consider calling
                         //    ActivityCompat#requestPermissions
                         // here to request the missing permissions, and then overriding
                         //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
                         //                                          int[] grantResults)
                         // to handle the case where the user grants the permission. See the documentation
                         // for ActivityCompat#requestPermissions for more details.
                         return;
                     }
                     gatt.disconnect();
                     return;
                 }
                 BluetoothGattCharacteristic charac = service.getCharacteristic(LED_CHAR_UUID);
                 if (charac == null) {
                     appendLog("Characteristic not found, UUID wrong?");
                     safeSetStatus("Characteristic not found, skipping this device");
                     setBatchControlsEnabled(true);
                     gatt.disconnect();
                     return;
                 }
                 charac.setValue(new byte[]{commandToSend});
                 if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                     appendLog("No write permission, abort.");
                     setBatchControlsEnabled(true);
                     gatt.disconnect();
                     return;
                 }
                 boolean writeOk = false;
                 try {
                     writeOk = gatt.writeCharacteristic(charac);
                 } catch (Exception e) {
                     appendLog("writeCharacteristic() exception: " + e.getMessage());
                 }
                 appendLog("Try write command 0x" + Integer.toHexString(commandToSend & 0xFF)
                         + ", writeCharacteristic returns: " + writeOk);
                 // [旧版·单灯] appendLog("Try write command, writeCharacteristic returns: " + writeOk);
                 if (!writeOk) {
                     appendLog("Write command failed, skip this device");
                     setBatchControlsEnabled(true);
                     gatt.disconnect();
                 }
             }

             @Override
             public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
                 if (destroyed) return;
                 appendLog("Write complete: " + gatt.getDevice().getAddress()
                         + ", value=" + characteristic.getIntValue(BluetoothGattCharacteristic.FORMAT_UINT8, 0)
                         + (status == BluetoothGatt.GATT_SUCCESS ? " (Success)" : " (Fail)"));
                 if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                     // TODO: Consider calling
                     //    ActivityCompat#requestPermissions
                     // here to request the missing permissions, and then overriding
                     //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
                     //                                          int[] grantResults)
                     // to handle the case where the user grants the permission. See the documentation
                     // for ActivityCompat#requestPermissions for more details.
                     return;
                 }
                 gatt.disconnect();
             }
         };

         BluetoothGatt gatt;
         if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
             gatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
             appendLog("Called connectGatt(..., TRANSPORT_LE)");
         } else {
             gatt = device.connectGatt(this, false, gattCallback);
             appendLog("Called connectGatt(...)");
         }
     }

    // ----------- 距离测试 (Test 3) -----------
    private void startDistanceTest() {
        if (!hasAllPermissions()) {
            checkAndRequestPermissions();
            safeSetStatus(getString(R.string.permission_denied));
            return;
        }
        String scenarioText = (String) spinnerScenario.getSelectedItem();
        String scenario = scenarioText != null && scenarioText.length() >= 1 ? scenarioText.substring(0, 1) : "a";
        float distance;
        try {
            distance = Float.parseFloat(etDistance.getText().toString().trim());
        } catch (NumberFormatException e) {
            safeToast(getString(R.string.enter_valid_distance));
            return;
        }

        safeSetEnabled(btnRunDistanceTest, false);
        safeSetText(tvLog, "");
        safeSetStatus(getString(R.string.dist_test_scanning));
        appendLog("Distance test: scenario=" + scenario + ", distance=" + distance + "m");

        final List<Integer> rssiList = new ArrayList<>();
        final BluetoothDevice[] foundDevice = new BluetoothDevice[1];

        ScanCallback scanCallback = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                BluetoothDevice device = result.getDevice();
                if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return;
                if (DEVICE_NAME.equals(device.getName())) {
                    rssiList.add(result.getRssi());
                    if (foundDevice[0] == null) foundDevice[0] = device;
                }
            }
            @Override
            public void onScanFailed(int errorCode) {
                if (destroyed) return;
                appendLog("Scan failed: " + errorCode);
                safeSetStatus(getString(R.string.scan_failed_short));
                safeSetEnabled(btnRunDistanceTest, true);
                finishDistanceTest(scenario, distance, 0, false, false, 0);
            }
        };

        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) return;
        scanner.startScan(scanCallback);

        handler.postDelayed(() -> {
            if (destroyed) return;
            if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED) {
                scanner.stopScan(scanCallback);
            }
            int avgRssi = rssiList.isEmpty() ? 0 : (int) rssiList.stream().mapToInt(Integer::intValue).average().orElse(0);
            if (foundDevice[0] == null) {
                appendLog("No QBLE found.");
                safeSetStatus(getString(R.string.device_not_found_short));
                safeSetEnabled(btnRunDistanceTest, true);
                finishDistanceTest(scenario, distance, avgRssi, false, false, 0);
            } else {
                appendLog("Found device, RSSI avg=" + avgRssi + ", connecting...");
                connectAndDo10Writes(foundDevice[0], scenario, distance, avgRssi);
            }
        }, DIST_TEST_SCAN_PERIOD);
    }

    private void connectAndDo10Writes(BluetoothDevice device, String scenario, float distance, int rssi) {
        if (destroyed) return;
        safeSetStatus(getString(R.string.connecting));

        final int[] writeSuccessCount = {0};
        final BluetoothGattCharacteristic[] charRef = new BluetoothGattCharacteristic[1];

        BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
            @SuppressLint("MissingPermission")
            @Override
            public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
                if (destroyed) return;
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    appendLog("Connected, discovering services...");
                    gatt.discoverServices();
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    appendLog("Disconnected.");
                    try { gatt.close(); } catch (Exception ignored) {}
                    if (writeSuccessCount[0] < 0) return; // already finished
                    safeSetEnabled(btnRunDistanceTest, true);
                    safeSetStatus(getString(R.string.ready));
                }
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt gatt, int status) {
                if (destroyed) return;
                BluetoothGattService service = gatt.getService(LED_SERVICE_UUID);
                if (service == null) {
                    appendLog("Service not found");
                    finishDistanceTest(scenario, distance, rssi, true, false, 0);
                    if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) gatt.disconnect();
                    return;
                }
                BluetoothGattCharacteristic ch = service.getCharacteristic(LED_CHAR_UUID);
                if (ch == null) {
                    appendLog("Characteristic not found");
                    finishDistanceTest(scenario, distance, rssi, true, false, 0);
                    if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) gatt.disconnect();
                    return;
                }
                charRef[0] = ch;
                safeSetStatus(getString(R.string.writing, 1));
                ch.setValue(new byte[]{0x01});
                try {
                    if (gatt.writeCharacteristic(ch)) {
                        // will continue in onCharacteristicWrite
                    } else {
                        appendLog("First write failed");
                        finishDistanceTest(scenario, distance, rssi, true, true, 0);
                        if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) gatt.disconnect();
                    }
                } catch (Exception e) {
                    appendLog("Write exception: " + e.getMessage());
                    finishDistanceTest(scenario, distance, rssi, true, true, 0);
                    if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) gatt.disconnect();
                }
            }

            @Override
            public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
                if (destroyed) return;
                if (status == BluetoothGatt.GATT_SUCCESS) writeSuccessCount[0]++;
                int next = writeSuccessCount[0] + 1;
                appendLog("Write " + writeSuccessCount[0] + "/10 " + (status == BluetoothGatt.GATT_SUCCESS ? "OK" : "Fail"));

                if (next <= 10) {
                    safeSetStatus(getString(R.string.writing, next));
                    characteristic.setValue(new byte[]{0x01});
                    try {
                        if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                            // TODO: Consider calling
                            //    ActivityCompat#requestPermissions
                            // here to request the missing permissions, and then overriding
                            //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
                            //                                          int[] grantResults)
                            // to handle the case where the user grants the permission. See the documentation
                            // for ActivityCompat#requestPermissions for more details.
                            return;
                        }
                        if (!gatt.writeCharacteristic(characteristic)) {
                            appendLog("Write " + next + " failed to send");
                        }
                    } catch (Exception e) {
                        appendLog("Write exception: " + e.getMessage());
                        finishDistanceTest(scenario, distance, rssi, true, true, writeSuccessCount[0]);
                        if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) gatt.disconnect();
                    }
                } else {
                    finishDistanceTest(scenario, distance, rssi, true, true, writeSuccessCount[0]);
                    writeSuccessCount[0] = -1;
                    if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) gatt.disconnect();
                }
            }
        };

        BluetoothGatt gatt;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            gatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        } else {
            gatt = device.connectGatt(this, false, gattCallback);
        }
    }

    private void finishDistanceTest(String scenario, float distance, int rssi, boolean scanOk, boolean connectOk, int writeSuccess) {
        DistTestResult r = new DistTestResult(scenario, distance, rssi, scanOk, connectOk, writeSuccess);
        distTestResults.add(r);
        updateDistResultsDisplay();
        runOnUiThread(() -> safeSetEnabled(btnRunDistanceTest, true));
        safeSetStatus(getString(R.string.test_done, writeSuccess));
    }

    private void updateDistResultsDisplay() {
        StringBuilder sb = new StringBuilder();
        sb.append("Scene,Distance,RSSI,Scan,Connect,Write\n");
        for (DistTestResult r : distTestResults) {
            sb.append(r.toCsvRow()).append("\n");
        }
        safeSetText(tvDistResults, sb.length() > 0 ? sb.toString() : getString(R.string.no_data_yet));

        String interp = buildInterpretationText();
        safeSetText(tvDistInterpret, interp != null ? interp : getString(R.string.no_data_yet));
    }

    private String getScenarioDisplayName(String scenario) {
        String[] arr = getResources().getStringArray(R.array.scenarios);
        int idx = scenario != null && scenario.length() >= 1 ? scenario.charAt(0) - 'a' : 0;
        if (idx >= 0 && idx < arr.length) return arr[idx];
        return scenario != null ? scenario : "?";
    }

    private String getRssiLevel(int rssi) {
        if (rssi > -65) return getString(R.string.interp_rssi_strong);
        if (rssi > -85) return getString(R.string.interp_rssi_moderate);
        if (rssi > -95) return getString(R.string.interp_rssi_weak);
        return getString(R.string.interp_rssi_veryweak);
    }

    private String getWriteStatus(int success) {
        if (success >= 10) return getString(R.string.interp_write_pass);
        if (success >= 9) return getString(R.string.interp_write_marginal);
        return getString(R.string.interp_write_fail);
    }

    private boolean isOverallValid(DistTestResult r) {
        return r.scanOk && r.connectOk && r.writeSuccess >= 9;
    }

    private String buildInterpretationText() {
        if (distTestResults.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < distTestResults.size(); i++) {
            DistTestResult r = distTestResults.get(i);
            String scenarioName = getScenarioDisplayName(r.scenario);
            String rssiLevel = getRssiLevel(r.rssi);
            String writeStatus = getWriteStatus(r.writeSuccess);
            String overall = isOverallValid(r) ? getString(R.string.interp_overall_valid) : getString(R.string.interp_overall_invalid);
            String scanStr = r.scanOk ? "OK" : "Fail";
            String connectStr = r.connectOk ? "OK" : "Fail";
            sb.append(getString(R.string.interp_result_header,
                    i + 1, scenarioName, r.distance, r.rssi, rssiLevel,
                    scanStr, connectStr, r.writeSuccess, writeStatus, overall));
            if (i < distTestResults.size() - 1) sb.append("\n\n");
        }
        return sb.toString();
    }

    private void exportToClipboard(String mode) {
        if (distTestResults.isEmpty()) {
            safeToast(getString(R.string.no_data_export));
            return;
        }
        String content;
        if ("table".equals(mode)) {
            StringBuilder sb = new StringBuilder("Scene,Distance(m),RSSI(dBm),Scan,Connect,Write\n");
            for (DistTestResult r : distTestResults) sb.append(r.toCsvRow()).append("\n");
            content = sb.toString();
        } else if ("interpret".equals(mode)) {
            content = buildInterpretationText();
        } else {
            StringBuilder sb = new StringBuilder("=== Table (表格) ===\n");
            sb.append("Scene,Distance(m),RSSI(dBm),Scan,Connect,Write\n");
            for (DistTestResult r : distTestResults) sb.append(r.toCsvRow()).append("\n");
            sb.append("\n=== Interpretation (解读) ===\n\n");
            sb.append(buildInterpretationText());
            content = sb.toString();
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("DistanceTest", content));
            safeToast(getString(R.string.copied_clipboard));
        }
    }

    // ----------- UI防闪退安全方法 -----------
     private void safeSetText(TextView view, String text) {
         if (destroyed || view == null) return;
         runOnUiThread(() -> {
             try { view.setText(text); } catch (Exception ignored) {}
         });
     }
     private void safeSetStatus(String text) {
         safeSetText(tvStatus, text);
     }
     private void safeSetEnabled(View view, boolean enabled) {
         if (destroyed || view == null) return;
         runOnUiThread(() -> {
             try { view.setEnabled(enabled); } catch (Exception ignored) {}
         });
     }
     private void safeToast(String msg) {
         if (destroyed) return;
         runOnUiThread(() -> {
             try { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); } catch (Exception ignored) {}
         });
     }
     private void appendLog(String msg) {
         if (destroyed || tvLog == null) return;
         runOnUiThread(() -> {
             try {
                 tvLog.append(msg + "\n");
                 final View parent = (View) tvLog.getParent();
                 if (parent instanceof ScrollView) {
                     parent.post(() -> ((ScrollView)parent).fullScroll(View.FOCUS_DOWN));
                 }
             } catch (Exception e) {
                 Log.e(TAG, "appendLog error: " + e.getMessage());
             }
         });
     }

     @Override
     public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
         super.onRequestPermissionsResult(requestCode, permissions, grantResults);
         if (requestCode == REQ_CODE) {
             if (hasAllPermissions()) {
                 initBluetooth();
             } else {
                 safeToast("No Bluetooth/Location permission, cannot use App");
                 finish();
             }
         }
     }
 }


/*
 * ====================================================================
 * [旧版·完整 MainActivity 备份] 约 700 行注释代码
 * --------------------------------------------------------------------
 * 这是更早一版的 BLE 扫描/连接实现（含 ScanSettings、超时、onPause 停扫等）。
 * 与当前活跃代码并行保留，仅作极端回退参考；正常回退「单灯+双灯试验前」
 * 请按文件顶部的 [旧版·单灯] 注释操作即可，不必启用本段。
 * ====================================================================
 */
//package com.example.blemulticontrol;
//
//import android.Manifest;
//import android.annotation.SuppressLint;
//import android.app.Activity;
//import android.bluetooth.BluetoothAdapter;
//import android.bluetooth.BluetoothDevice;
//import android.bluetooth.BluetoothGatt;
//import android.bluetooth.BluetoothGattCallback;
//import android.bluetooth.BluetoothGattCharacteristic;
//import android.bluetooth.BluetoothGattService;
//import android.bluetooth.BluetoothManager;
//import android.bluetooth.BluetoothProfile;
//import android.bluetooth.le.BluetoothLeScanner;
//import android.bluetooth.le.ScanCallback;
//import android.bluetooth.le.ScanFilter;
//import android.bluetooth.le.ScanRecord;
//import android.bluetooth.le.ScanResult;
//import android.bluetooth.le.ScanSettings;
//import android.content.Intent;
//import android.content.pm.PackageManager;
//import android.os.Build;
//import android.os.Bundle;
//import android.os.Handler;
//import android.os.Looper;
//import android.os.ParcelUuid;
//import android.util.Log;
//import android.view.View;
//import android.widget.Button;
//import android.widget.ScrollView;
//import android.widget.TextView;
//import android.widget.Toast;
//
//import androidx.annotation.NonNull;
//import androidx.core.app.ActivityCompat;
//
//import java.util.ArrayList;
//import java.util.Collections;
//import java.util.List;
//import java.util.UUID;
//import java.util.concurrent.atomic.AtomicBoolean;
//import android.os.ParcelUuid;
//import android.bluetooth.le.ScanFilter;
//import android.bluetooth.le.ScanSettings;
//
//
///*
// * 需要在 res/values/strings.xml 中提供的字符串键：
// *   ready, permission_denied, scanning, scan_failed, found_devices, all_done, device_not_found
// * 示例：
// *   <string name="ready">Ready</string>
// *   <string name="permission_denied">Permission denied</string>
// *   <string name="scanning">Scanning…</string>
// *   <string name="scan_failed">Scan failed</string>
// *   <string name="found_devices">Found %1$d devices</string>
// *   <string name="all_done">All done</string>
// *   <string name="device_not_found">No device found</string>
// */
//
//public class MainActivity extends Activity {
//
//    private static final String TAG = "BLEMultiControl";
//    private static final String DEVICE_NAME = "QBLE";
//
//    // 固定为你当前项目使用的 UUID
//    private static final UUID LED_SERVICE_UUID = UUID.fromString("19B10000-E8F2-537E-4F6C-D104768A1214");
//    private static final UUID LED_CHAR_UUID    = UUID.fromString("19B10001-E8F2-537E-4F6C-D104768A1214");
//
//    private static final long SCAN_PERIOD_MS  = 5_000;  // 扫描时长
//    private static final long OP_TIMEOUT_MS   = 6_000;  // 单设备操作超时，防卡死
//    private static final int  REQ_CODE        = 1001;
//
//    private BluetoothAdapter bluetoothAdapter;
//    private BluetoothLeScanner scanner;
//
//    private final List<BluetoothDevice> targetDevices = new ArrayList<>();
//    private int deviceIndex = 0;
//    private byte commandToSend = 0x01;
//
//    private final Handler handler = new Handler(Looper.getMainLooper());
//
//    private Button btnOn, btnOff;
//    private TextView tvStatus, tvLog;
//
//    private boolean destroyed = false;
//
//    private ScanCallback scanCallback;         // 成员化，便于生命周期关闭
//    private BluetoothGatt currentGatt;         // 当前活跃连接，便于统一关闭
//
//    // ===== 生命周期 =====
//
//    @Override
//    protected void onCreate(Bundle savedInstanceState) {
//        super.onCreate(savedInstanceState);
//        setContentView(R.layout.activity_main);
//
//        btnOn    = findViewById(R.id.btnOn);
//        btnOff   = findViewById(R.id.btnOff);
//        tvStatus = findViewById(R.id.tvStatus);
//        tvLog    = findViewById(R.id.tvLog);
//
//        findViewById(R.id.btnA).setOnClickListener(v -> startProcess((byte) 'A'));
//        findViewById(R.id.btnB).setOnClickListener(v -> startProcess((byte) 'B'));
//        findViewById(R.id.btnC).setOnClickListener(v -> startProcess((byte) 'C'));
//        findViewById(R.id.btnD).setOnClickListener(v -> startProcess((byte) 'D'));
//        findViewById(R.id.btnE).setOnClickListener(v -> startProcess((byte) 'E'));
//        findViewById(R.id.btnF).setOnClickListener(v -> startProcess((byte) 'F'));
//
//        btnOn.setOnClickListener(v -> startProcess((byte) 0x01));
//        btnOff.setOnClickListener(v -> startProcess((byte) 0x00));
//
//        safeSetStatus(getString(R.string.ready));
//        checkAndRequestPermissions();
//    }
//
//    @Override
//    protected void onPause() {
//        super.onPause();
//        stopScanIfNeeded();
//    }
//
//    @Override
//    protected void onDestroy() {
//        destroyed = true;
//        handler.removeCallbacksAndMessages(null);
//        stopScanIfNeeded();
//        safeCloseGatt(currentGatt);
//        super.onDestroy();
//    }
//
//    // 放在 MainActivity 类内部（任意位置）
//    private boolean isLocationEnabled() {
//        android.location.LocationManager lm =
//                (android.location.LocationManager) getSystemService(LOCATION_SERVICE);
//        if (lm == null) return true;
//        try {
//            return lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)
//                    || lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER);
//        } catch (Exception e) {
//            return true; // 某些机型可能抛异常，默认不拦截
//        }
//    }
//
//
//    // ===== 权限与蓝牙初始化 =====
//
//    private String[] requiredPermissions() {
//        if (Build.VERSION.SDK_INT >= 31) {
//            return new String[] {
//                    Manifest.permission.BLUETOOTH_SCAN,
//                    Manifest.permission.BLUETOOTH_CONNECT
//                    // 如需手机端发广告：Manifest.permission.BLUETOOTH_ADVERTISE
//            };
//        } else {
//            return new String[] {
//                    Manifest.permission.ACCESS_FINE_LOCATION,
//                    Manifest.permission.BLUETOOTH,
//                    Manifest.permission.BLUETOOTH_ADMIN
//            };
//        }
//    }
//
//    private boolean hasAllPermissions() {
//        for (String p : requiredPermissions()) {
//            if (ActivityCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
//                return false;
//            }
//        }
//        return true;
//    }
//
//    private void checkAndRequestPermissions() {
//        if (!hasAllPermissions()) {
//            ActivityCompat.requestPermissions(this, requiredPermissions(), REQ_CODE);
//        } else {
//            initBluetooth();
//        }
//    }
//
//    private void initBluetooth() {
//        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
//        bluetoothAdapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
//
//        if (bluetoothAdapter == null) {
//            safeToast("Bluetooth not supported");
//            finish();
//            return;
//        }
//
//        if (!bluetoothAdapter.isEnabled()) {
//            // 友好地请求开启蓝牙，而不是直接 finish()
//            try {
//                Intent enableBt = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
//                if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                    // TODO: Consider calling
//                    //    ActivityCompat#requestPermissions
//                    // here to request the missing permissions, and then overriding
//                    //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                    //                                          int[] grantResults)
//                    // to handle the case where the user grants the permission. See the documentation
//                    // for ActivityCompat#requestPermissions for more details.
//                    return;
//                }
//                startActivity(enableBt);
//                safeToast("Please turn on Bluetooth");
//            } catch (Exception ignored) { }
//            return;
//        }
//
//        scanner = bluetoothAdapter.getBluetoothLeScanner();
//        if (scanner == null) {
//            safeToast("BLE scanner unavailable");
//        }
//    }
//
//    // ===== 主流程：扫描 → 逐台连接/写入 → 断开推进 =====
//
//    private void startProcess(byte command) {
//        if (!hasAllPermissions()) {
//            checkAndRequestPermissions();
//            safeSetStatus(getString(R.string.permission_denied));
//            return;
//        }
//        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
//            initBluetooth();
//            safeSetStatus(getString(R.string.permission_denied));
//            return;
//        }
//
//        commandToSend = command;
//        targetDevices.clear();
//        deviceIndex = 0;
//
//        safeSetEnabled(btnOn, false);
//        safeSetEnabled(btnOff, false);
//        safeSetStatus(getString(R.string.scanning));
//        safeSetText(tvLog, "");
//        appendLog("Start scanning…");
//
//        scanDevices();
//    }
//
//
//    private void scanDevices() {
//        if (scanner == null) {
//            initBluetooth();
//            if (scanner == null) { appendLog("Scanner unavailable"); enableButtons(); return; }
//        }
//
//        // 1) 权限 + 定位开关（10/11 机型）
//        if (!ensureScanPermissions()) return;
//        if (Build.VERSION.SDK_INT < 31 && !isLocationEnabled()) {
//            appendLog("Location is OFF. Turn it on for BLE scan on Android 10/11.");
//            safeToast("请到设置开启定位开关（Android 10/11 扫描需要）");
//            return;
//        }
//
//        // 2) 不用系统层过滤；在回调里自己筛
//        ScanSettings settings = new ScanSettings.Builder()
//                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
//                .build();
//
//        scanCallback = new ScanCallback() {
//            @Override
//            public void onScanResult(int cbType, ScanResult result) {
//                BluetoothDevice d = result.getDevice();
//
//                // 读取广播里的名字（有些机型 device.getName() 恒为 null）
//                ScanRecord rec = result.getScanRecord();
//                String name = null;
//                if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                    // TODO: Consider calling
//                    //    ActivityCompat#requestPermissions
//                    // here to request the missing permissions, and then overriding
//                    //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                    //                                          int[] grantResults)
//                    // to handle the case where the user grants the permission. See the documentation
//                    // for ActivityCompat#requestPermissions for more details.
//                    return;
//                }
//                if (d != null && d.getName() != null) name = d.getName();
//                else if (rec != null && rec.getDeviceName() != null) name = rec.getDeviceName();
//
//                List<ParcelUuid> uuids = (rec != null) ? rec.getServiceUuids() : null;
//
//                appendLog("-> " + (name == null ? "(no-name)" : name)
//                        + "  " + (d != null ? d.getAddress() : "no-addr")
//                        + "  rssi=" + result.getRssi()
//                        + "  uuids=" + uuids);
//
//                // ★ 临时：把看到的设备全部加入；后续在 onServicesDiscovered() 里再过滤
//                if (d != null && !containsDevice(targetDevices, d)) {
//                    targetDevices.add(d);
//                }
//            }
//
//            @Override
//            public void onBatchScanResults(List<ScanResult> results) {
//                for (ScanResult r : results) onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, r);
//            }
//
//            @Override
//            public void onScanFailed(int errorCode) {
//                appendLog("Scan failed, code: " + errorCode);
//                safeSetStatus(getString(R.string.scan_failed));
//                enableButtons();
//            }
//        };
//
//
//
//
//        // 3) 启动扫描（无 filters）
//        scanner.startScan(null, settings, scanCallback);
//        appendLog("Scanning without system filters…");
//
//        handler.postDelayed(() -> {
//            if (destroyed) return;
//            stopScanIfNeeded();
//            if (targetDevices.isEmpty()) {
//                safeSetStatus(getString(R.string.device_not_found));
//                appendLog("No QBLE device found.");
//                enableButtons();
//            } else {
//                safeSetStatus(getString(R.string.found_devices, targetDevices.size()));
//                appendLog("Scan finished, " + targetDevices.size() + " device(s) found.");
//                deviceIndex = 0;
//                controlNextDevice();
//            }
//        }, SCAN_PERIOD_MS);
//    }
//
//
//    private void enableButtons(){ safeSetEnabled(btnOn, true); safeSetEnabled(btnOff, true); }
//
//
//    private void stopScanIfNeeded() {
//        if (scanner != null && scanCallback != null) {
//            if (Build.VERSION.SDK_INT < 31 || ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED) {
//                try { scanner.stopScan(scanCallback); } catch (Exception ignored) {}
//            }
//            scanCallback = null;
//        }
//    }
//
//    private void controlNextDevice() {
//        if (destroyed) return;
//
//        if (deviceIndex >= targetDevices.size()) {
//            safeSetStatus(getString(R.string.all_done));
//            appendLog("All operations completed!");
//            safeSetEnabled(btnOn, true);
//            safeSetEnabled(btnOff, true);
//            return;
//        }
//
//        final BluetoothDevice device = targetDevices.get(deviceIndex);
//        safeSetStatus("Controlling device " + (deviceIndex + 1) + " / " + targetDevices.size());
//        appendLog("Connecting: " + device.getAddress());
//
//        if (!hasConnectPermission()) {
//            appendLog("No Bluetooth connect permission, abort.");
//            safeSetEnabled(btnOn, true);
//            safeSetEnabled(btnOff, true);
//            return;
//        }
//
//        final AtomicBoolean wrote = new AtomicBoolean(false);
//
//        BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
//            @SuppressLint("MissingPermission")
//            @Override
//            public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
//                if (destroyed) return;
//                appendLog("onConnectionStateChange: status=" + status + ", newState=" + newState);
//
//                if (newState == BluetoothProfile.STATE_CONNECTED) {
//                    try {
//                        String addr = (gatt.getDevice() != null) ? gatt.getDevice().getAddress() : "null";
//                        appendLog("Connected: " + addr);
//                    } catch (Exception e) {
//                        appendLog("Connected: address error: " + e.getMessage());
//                    }
//                    boolean discover = gatt.discoverServices();
//                    appendLog("discoverServices(): " + discover);
//                    // 启动单设备超时
//                    startOpTimeout(gatt);
//                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
//                    appendLog("Disconnected: " + device.getAddress());
//                    safeCloseGatt(gatt);
//                    // 推进到下一台
//                    handler.postDelayed(() -> {
//                        if (!destroyed) {
//                            deviceIndex++;
//                            controlNextDevice();
//                        }
//                    }, 200);
//                }
//            }
//
//            @Override
//            public void onServicesDiscovered(BluetoothGatt gatt, int status) {
//                if (destroyed) return;
//                appendLog("onServicesDiscovered: status=" + status + ", dev=" + gatt.getDevice().getAddress());
//
//                BluetoothGattService service = gatt.getService(LED_SERVICE_UUID);
//                if (service == null) {
//                    appendLog("Service not found: " + LED_SERVICE_UUID);
//                    if (hasConnectPermission())
//                        if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                            // TODO: Consider calling
//                            //    ActivityCompat#requestPermissions
//                            // here to request the missing permissions, and then overriding
//                            //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                            //                                          int[] grantResults)
//                            // to handle the case where the user grants the permission. See the documentation
//                            // for ActivityCompat#requestPermissions for more details.
//                            return;
//                        }gatt.disconnect();
//                    return;
//                }
//
//                BluetoothGattCharacteristic ch = service.getCharacteristic(LED_CHAR_UUID);
//                if (ch == null) {
//                    appendLog("Characteristic not found: " + LED_CHAR_UUID);
//                    if (hasConnectPermission()) gatt.disconnect();
//                    return;
//                }
//
//                int props = ch.getProperties();
//                boolean canWrite = (props & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
//                        || (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
//
//                if (!canWrite) {
//                    appendLog("Characteristic not writable, props=" + props);
//                    if (hasConnectPermission()) gatt.disconnect();
//                    return;
//                }
//
//                // 依据固件特性选择：WRITE_TYPE_DEFAULT(有响应) 或 WRITE_TYPE_NO_RESPONSE
//                ch.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
//                ch.setValue(new byte[]{commandToSend});
//
//                boolean ok = false;
//                try {
//                    ok = gatt.writeCharacteristic(ch);
//                } catch (Exception e) {
//                    appendLog("writeCharacteristic() exception: " + e.getMessage());
//                }
//                appendLog("writeCharacteristic(): " + ok);
//
//                if (!ok) {
//                    if (hasConnectPermission()) gatt.disconnect();
//                }
//            }
//
//            @Override
//            public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
//                if (destroyed) return;
//                int value = -1;
//                try {
//                    Integer v = characteristic.getIntValue(BluetoothGattCharacteristic.FORMAT_UINT8, 0);
//                    value = (v != null) ? v : -1;
//                } catch (Exception ignored) {}
//
//                appendLog("Write complete: " + gatt.getDevice().getAddress()
//                        + ", value=" + value
//                        + (status == BluetoothGatt.GATT_SUCCESS ? " (Success)" : " (Fail)"));
//                wrote.set(true);
//
//                if (hasConnectPermission()) {
//                    try {
//                        if (ActivityCompat.checkSelfPermission(MainActivity.this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                            // TODO: Consider calling
//                            //    ActivityCompat#requestPermissions
//                            // here to request the missing permissions, and then overriding
//                            //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                            //                                          int[] grantResults)
//                            // to handle the case where the user grants the permission. See the documentation
//                            // for ActivityCompat#requestPermissions for more details.
//                            return;
//                        }
//                        gatt.disconnect(); } catch (Exception ignored) {}
//                }
//            }
//        };
//
//        // 建立连接
//        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
//            currentGatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
//            appendLog("connectGatt(..., TRANSPORT_LE)");
//        } else {
//            currentGatt = device.connectGatt(this, false, gattCallback);
//            appendLog("connectGatt(...)");
//        }
//    }
//
//    // ===== 工具与安全封装 =====
//
//    private boolean hasConnectPermission() {
//        return Build.VERSION.SDK_INT < 31
//                || ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
//    }
//
//    private void startOpTimeout(BluetoothGatt gatt) {
//        handler.postDelayed(() -> {
//            if (destroyed) return;
//            try {
//                appendLog("Operation timeout, force disconnect");
//                if (hasConnectPermission())
//                    if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                        // TODO: Consider calling
//                        //    ActivityCompat#requestPermissions
//                        // here to request the missing permissions, and then overriding
//                        //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                        //                                          int[] grantResults)
//                        // to handle the case where the user grants the permission. See the documentation
//                        // for ActivityCompat#requestPermissions for more details.
//                        return;
//                    }gatt.disconnect();
//            } catch (Exception ignored) {}
//        }, OP_TIMEOUT_MS);
//    }
//
//    private void safeCloseGatt(BluetoothGatt g) {
//        if (g == null) return;
//        try {
//            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
//                // TODO: Consider calling
//                //    ActivityCompat#requestPermissions
//                // here to request the missing permissions, and then overriding
//                //   public void onRequestPermissionsResult(int requestCode, String[] permissions,
//                //                                          int[] grantResults)
//                // to handle the case where the user grants the permission. See the documentation
//                // for ActivityCompat#requestPermissions for more details.
//                return;
//            }
//            g.disconnect(); } catch (Exception ignored) {}
//        try { g.close(); } catch (Exception ignored) {}
//        if (g == currentGatt) currentGatt = null;
//    }
//
//    private boolean containsDevice(List<BluetoothDevice> list, BluetoothDevice d) {
//        if (d == null) return false;
//        String a = d.getAddress();
//        for (BluetoothDevice x : list) {
//            if (a.equals(x.getAddress())) return true;
//        }
//        return false;
//    }
//
//    private void safeSetText(TextView view, String text) {
//        if (destroyed || view == null) return;
//        runOnUiThread(() -> { try { view.setText(text); } catch (Exception ignored) {} });
//    }
//
//    private void safeSetStatus(String text) { safeSetText(tvStatus, text); }
//
//    private void safeSetEnabled(View view, boolean enabled) {
//        if (destroyed || view == null) return;
//        runOnUiThread(() -> { try { view.setEnabled(enabled); } catch (Exception ignored) {} });
//    }
//
//    private void safeToast(String msg) {
//        if (destroyed) return;
//        runOnUiThread(() -> { try { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); } catch (Exception ignored) {} });
//    }
//
//    private void appendLog(String msg) {
//        if (destroyed || tvLog == null) return;
//        runOnUiThread(() -> {
//            try {
//                tvLog.append(msg + "\n");
//                View parent = (View) tvLog.getParent();
//                if (parent instanceof ScrollView) {
//                    parent.post(() -> ((ScrollView) parent).fullScroll(View.FOCUS_DOWN));
//                }
//            } catch (Exception e) {
//                Log.e(TAG, "appendLog error: " + e.getMessage());
//            }
//        });
//    }
//
//    // ===== 权限结果回调 =====
//
//    @Override
//    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
//                                           @NonNull int[] grantResults) {
//        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
//        if (requestCode == REQ_CODE) {
//            if (hasAllPermissions()) {
//                initBluetooth();
//            } else {
//                safeToast("No required permissions, cannot use App");
//                finish();
//            }
//        }
//    }
//
//    // 放在 MainActivity 类内部（任意位置都行）
//    private boolean ensureScanPermissions() {
//        if (Build.VERSION.SDK_INT >= 31) {
//            // Android 12+ 需要 BLUETOOTH_SCAN / CONNECT
//            boolean hasScan =
//                    ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
//                            == PackageManager.PERMISSION_GRANTED;
//            boolean hasConn =
//                    ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
//                            == PackageManager.PERMISSION_GRANTED;
//            if (!hasScan || !hasConn) {
//                ActivityCompat.requestPermissions(
//                        this,
//                        new String[]{ Manifest.permission.BLUETOOTH_SCAN,
//                                Manifest.permission.BLUETOOTH_CONNECT },
//                        REQ_CODE
//                );
//                return false;
//            }
//            return true;
//        } else {
//            // Android 10/11 需要 FINE LOCATION 才能扫描 BLE
//            boolean hasLoc =
//                    ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
//                            == PackageManager.PERMISSION_GRANTED;
//            if (!hasLoc) {
//                ActivityCompat.requestPermissions(
//                        this,
//                        new String[]{ Manifest.permission.ACCESS_FINE_LOCATION },
//                        REQ_CODE
//                );
//                return false;
//            }
//            return true;
//        }
//    }
//
//}
