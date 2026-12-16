import path from "path";
import dataApp from "./vars/variables";
import { exec } from "child_process";
import type Edge from "electron-edge-js";
import { Logger } from "./logger";

const logger = new Logger("Vault");

const edge: typeof Edge | null = dataApp.getValue("isWindows")
  ? // eslint-disable-next-line @typescript-eslint/no-require-imports
    require("electron-edge-js")
  : null;

type AuthWindows = "Verified" | "NotVerified" | "DeviceBusy" | "Canceled";

let windowsHelloAuth: Edge.Func<number, AuthWindows> | undefined;

const getWindowsHelloAuth = () => {
  const winMetadataDir = path.join(
    process.env.WINDIR || "C:\\Windows",
    "System32",
    "WinMetadata",
  );

  const mainWindow = dataApp.getValue("mainWindow");
  const hwndBuffer = mainWindow?.getNativeWindowHandle();
  const hwnd = hwndBuffer
    ? hwndBuffer.length >= 8
      ? Number(hwndBuffer.readBigUInt64LE(0))
      : hwndBuffer.readUInt32LE(0)
    : 0;

  if (windowsHelloAuth) return { auth: windowsHelloAuth, hwnd };

  windowsHelloAuth = edge?.func<number, AuthWindows>("cs", {
    source: `
      using System;
      using System.Runtime.InteropServices;
      using System.Runtime.InteropServices.WindowsRuntime;
      using System.Threading.Tasks;
      using Windows.Foundation;
      using Windows.Security.Credentials.UI;

      [ComImport]
      [Guid("39E050C3-4E74-441A-8DC0-B81104DF949C")]
      [InterfaceType(ComInterfaceType.InterfaceIsIInspectable)]
      public interface IUserConsentVerifierInterop
      {
          IAsyncOperation<UserConsentVerificationResult> RequestVerificationForWindowAsync(
              IntPtr appWindow,
              [MarshalAs(UnmanagedType.HString)] string message,
              ref Guid riid);
      }

      public class Startup
      {
          public Task<object> Invoke(object input)
          {
              var tcs = new TaskCompletionSource<object>();
              long hwndVal = input != null ? Convert.ToInt64(input) : 0;
              IntPtr hwnd = new IntPtr(hwndVal);

              IAsyncOperation<UserConsentVerificationResult> op;
              if (hwnd != IntPtr.Zero)
              {
                  var interop = (IUserConsentVerifierInterop)WindowsRuntimeMarshal.GetActivationFactory(typeof(UserConsentVerifier));
                  Guid riid = typeof(IAsyncOperation<UserConsentVerificationResult>).GUID;
                  op = interop.RequestVerificationForWindowAsync(hwnd, "Authenticate to unlock Vault", ref riid);
              }
              else
              {
                  op = UserConsentVerifier.RequestVerificationAsync("Authenticate to unlock Vault");
              }

              op.Completed = (asyncInfo, asyncStatus) =>
              {
                  if (asyncStatus == AsyncStatus.Completed)
                  {
                      tcs.TrySetResult(asyncInfo.GetResults().ToString());
                  }
                  else if (asyncStatus == AsyncStatus.Canceled)
                  {
                      tcs.TrySetResult("Canceled");
                  }
                  else
                  {
                      tcs.TrySetException(asyncInfo.ErrorCode ?? new Exception("Windows Hello verification failed"));
                  }
              };
              return tcs.Task;
          }
      }
    `,
    references: [
      "System.Runtime.dll",
      "System.Runtime.InteropServices.WindowsRuntime.dll",
      path.join(winMetadataDir, "Windows.Foundation.winmd"),
      path.join(winMetadataDir, "Windows.Security.winmd"),
    ],
  });

  return { auth: windowsHelloAuth, hwnd };
};

export const authenticateUser = async (): Promise<boolean> => {
  try {
    if (dataApp.getValue("isWindows")) {
      const { auth: authenticateWithWindowsHello, hwnd } =
        getWindowsHelloAuth();

      return await new Promise<boolean>((res) => {
        if (!authenticateWithWindowsHello) return res(true);

        const callback = (error: Error, result: AuthWindows) => {
          if (error) {
            logger.error("Error:", error);
            res(false);
          } else {
            logger.log("Windows Hello Authentication Result:", result);
            if (result === "DeviceBusy")
              authenticateWithWindowsHello(hwnd, callback);
            else if (result === "Verified") res(true);
            else res(false);
          }
        };

        authenticateWithWindowsHello(hwnd, callback);
      });
    } else {
      const res = await new Promise<boolean>((resolve) => {
        logger.log("Executing pkexec command.");
        exec('pkexec echo "ok"', (err) => {
          resolve(!err);
        });
      });
      return res;
    }
  } catch (e) {
    logger.error("Authentication error:", e);
    return false;
  }
};
