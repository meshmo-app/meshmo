import BitLogger
import Darwin
import Foundation

/// Embedded CPython 3.13 (BeeWare Python-Apple-support) running Reticulum and LXMF.
///
/// The interpreter is loaded from Frameworks/Python.framework with dlopen, and only three C API
/// functions are used, so the app links nothing from Python. The build phase written by
/// scripts/prepare_ios.py installs the standard library and packages under python/ in the
/// bundle. Swift and Python exchange JSON through C function pointers (python/app/brand_lxmf.py):
/// Swift passes `emit` and `radioWrite`, Python answers with `command` and `radioInput`.
final class BrandPythonRuntime: @unchecked Sendable {
    static let shared = BrandPythonRuntime()

    typealias Input = @convention(c) (UnsafeRawPointer?, Int) -> Void

    enum StartError: Error {
        case missingRuntime(String)
        case interpreter(String)
    }

    /// Events from Python, delivered on the main queue.
    var onEvent: (@MainActor ([String: Any]) -> Void)?
    /// Bytes for the antenna. Called on a Python thread; must return quickly.
    var onRadioWrite: (@Sendable (Data) -> Void)?

    private let thread = PythonThread()
    private let lock = NSLock()
    private var command: Input?
    private var radioInput: Input?
    private var started = false

    private init() {
        thread.stackSize = 8 << 20
        thread.name = "Python"
        thread.start()
    }

    var isRunning: Bool {
        lock.withLock { command != nil }
    }

    /// Starts the interpreter once and loads brand_lxmf. Later calls only report the outcome.
    func start(completion: @escaping @Sendable (Result<Void, Error>) -> Void) {
        thread.perform { [self] in
            if lock.withLock({ started }) {
                completion(isRunning ? .success(()) : .failure(StartError.interpreter("Python failed earlier")))
                return
            }
            lock.withLock { started = true }
            completion(Result { try boot() })
        }
    }

    /// Sends one JSON command to brand_lxmf (`cmd` names the handler).
    func send(_ request: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: request) else { return }
        thread.perform { [self] in
            guard let command = lock.withLock({ self.command }) else { return }
            data.withUnsafeBytes { command($0.baseAddress, data.count) }
        }
    }

    /// Bytes received from the antenna. Python only queues them, so any thread may call this.
    func radioReceived(_ data: Data) {
        guard let radioInput = lock.withLock({ self.radioInput }), !data.isEmpty else { return }
        data.withUnsafeBytes { radioInput($0.baseAddress, data.count) }
    }

    fileprivate func received(_ data: Data) {
        guard let event = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              let name = event["event"] as? String else { return }
        if name == "bridge" {
            // Arrives synchronously during boot(), on the Python thread.
            lock.withLock {
                command = Self.function(event["command"])
                radioInput = Self.function(event["radio_input"])
            }
            return
        }
        DispatchQueue.main.async {
            MainActor.assumeIsolated { self.onEvent?(event) }
        }
    }

    fileprivate func radioWrite(_ data: Data) {
        onRadioWrite?(data)
    }

    private static func function(_ value: Any?) -> Input? {
        guard let address = (value as? NSNumber)?.uintValue, address != 0,
              let pointer = UnsafeRawPointer(bitPattern: address) else { return nil }
        return unsafeBitCast(pointer, to: Input.self)
    }

    private func boot() throws {
        let bundle = Bundle.main
        guard let frameworks = bundle.privateFrameworksPath,
              let executable = bundle.executablePath else {
            throw StartError.missingRuntime("No bundle paths")
        }
        let home = bundle.bundlePath + "/python"
        guard FileManager.default.fileExists(atPath: home + "/app/brand_lxmf.py") else {
            throw StartError.missingRuntime("No python/ directory in the bundle")
        }
        guard let library = dlopen(frameworks + "/Python.framework/Python", RTLD_NOW | RTLD_GLOBAL) else {
            throw StartError.missingRuntime(dlerror().map { String(cString: $0) } ?? "dlopen failed")
        }

        typealias InitializeEx = @convention(c) (Int32) -> Void
        typealias RunSimpleString = @convention(c) (UnsafePointer<CChar>) -> Int32
        typealias SaveThread = @convention(c) () -> OpaquePointer?
        func symbol<T>(_ name: String, as type: T.Type) throws -> T {
            guard let pointer = dlsym(library, name) else { throw StartError.missingRuntime(name) }
            return unsafeBitCast(pointer, to: type)
        }
        let initialize = try symbol("Py_InitializeEx", as: InitializeEx.self)
        let run = try symbol("PyRun_SimpleString", as: RunSimpleString.self)
        let saveThread = try symbol("PyEval_SaveThread", as: SaveThread.self)

        // Python reads these once, in Py_InitializeEx. The bundle is read-only on a device.
        setenv("PYTHONHOME", home, 1)
        setenv("PYTHONDONTWRITEBYTECODE", "1", 1)
        setenv("PYTHONNOUSERSITE", "1", 1)
        setenv("PYTHONUTF8", "1", 1)
        initialize(0)

        let emitAddress = unsafeBitCast(brandPythonEmit, to: UInt.self)
        let radioAddress = unsafeBitCast(brandPythonRadioWrite, to: UInt.self)
        let script = """
        import site, sys
        sys.executable = \(Self.literal(executable))
        site.addsitedir(\(Self.literal(home + "/app_packages")))
        sys.path.insert(0, \(Self.literal(home + "/app")))
        import brand_lxmf
        brand_lxmf.attach(\(emitAddress), \(radioAddress))
        """
        let status = run(script)
        // Release the GIL: from now on Python runs on its own threads and ctypes callbacks.
        _ = saveThread()
        guard status == 0, isRunning else {
            throw StartError.interpreter("brand_lxmf did not load")
        }
        SecureLogger.info("Python runtime ready", category: .session)
    }

    /// A Python string literal (JSON strings are valid Python literals).
    private static func literal(_ value: String) -> String {
        let encoder = JSONEncoder()
        encoder.outputFormatting = .withoutEscapingSlashes
        return String(decoding: (try? encoder.encode(value)) ?? Data("\"\"".utf8), as: UTF8.self)
    }
}

private let brandPythonEmit: @convention(c) (UnsafePointer<CChar>?, Int) -> Void = { pointer, length in
    guard let pointer, length > 0 else { return }
    BrandPythonRuntime.shared.received(Data(bytes: pointer, count: length))
}

private let brandPythonRadioWrite: @convention(c) (UnsafePointer<CChar>?, Int) -> Void = { pointer, length in
    guard let pointer, length > 0 else { return }
    BrandPythonRuntime.shared.radioWrite(Data(bytes: pointer, count: length))
}

/// One long-lived thread with a large stack: the interpreter starts here and every command
/// runs here, in order.
private final class PythonThread: Thread, @unchecked Sendable {
    private let condition = NSCondition()
    private var jobs: [() -> Void] = []

    func perform(_ job: @escaping () -> Void) {
        condition.lock()
        jobs.append(job)
        condition.signal()
        condition.unlock()
    }

    override func main() {
        while true {
            condition.lock()
            while jobs.isEmpty { condition.wait() }
            let job = jobs.removeFirst()
            condition.unlock()
            job()
        }
    }
}
