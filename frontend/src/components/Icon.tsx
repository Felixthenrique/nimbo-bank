import {
  ArrowDownToLine,
  ArrowUpToLine,
  ArrowLeftRight,
  ReceiptText,
  ChevronLeft,
  RefreshCw,
  Copy,
  Plus,
  Check,
  KeyRound,
  Trash2,
  Search,
  Shuffle,
  Mail,
  IdCard,
  Smartphone,
  Eye,
  EyeOff,
  QrCode,
  ScanQrCode,
  ClipboardPaste,
  CreditCard,
  Cloud,
  House,
  LayoutGrid,
  Pencil,
  ShieldCheck,
  LogOut,
  CircleX,
  HandCoins,
  Banknote,
  Share2,
  CalendarDays,
  LockKeyhole,
  UserRound,
  Camera,
  CameraOff,
  ImageUp,
  Download,
  Send,
  ChevronRight,
  ChevronDown,
  Gauge,
} from "lucide-react";

const icons = {
  deposit: Banknote,
  receive: ArrowDownToLine,
  share: Share2,
  calendar: CalendarDays,
  lock: LockKeyhole,
  user: UserRound,
  withdraw: ArrowUpToLine,
  transfer: ArrowLeftRight,
  statement: ReceiptText,
  back: ChevronLeft,
  refresh: RefreshCw,
  copy: Copy,
  plus: Plus,
  check: Check,
  key: KeyRound,
  trash: Trash2,
  search: Search,
  shuffle: Shuffle,
  email: Mail,
  cpf: IdCard,
  phone: Smartphone,
  show: Eye,
  hide: EyeOff,
  qr: QrCode,
  scan: ScanQrCode,
  paste: ClipboardPaste,
  card: CreditCard,
  reserve: Cloud,
  home: House,
  menu: LayoutGrid,
  edit: Pencil,
  shield: ShieldCheck,
  logout: LogOut,
  closeAccount: CircleX,
  loan: HandCoins,
  score: Gauge,
  camera: Camera,
  cameraOff: CameraOff,
  image: ImageUp,
  download: Download,
  send: Send,
  next: ChevronRight,
  down: ChevronDown,
};

export type IconName = keyof typeof icons | "pix";

export function Icon({ name, size = 22 }: { name: IconName; size?: number }) {
  if (name === "pix") {
    // Símbolo do Pix disponível no Material Icons (Google), licença Apache 2.0.
    return (
      <svg
        width={size}
        height={size}
        viewBox="0 0 24 24"
        fill="currentColor"
        aria-hidden="true"
      >
        <path d="M15.45,16.52l-3.01-3.01c-0.11-0.11-0.24-0.13-0.31-0.13s-0.2,0.02-0.31,0.13L8.8,16.53c-0.34,0.34-0.87,0.89-2.64,0.89 l3.71,3.7c1.17,1.17,3.07,1.17,4.24,0l3.72-3.71C16.92,17.41,16.16,17.23,15.45,16.52z" />
        <path d="M8.8,7.47l3.02,3.02c0.08,0.08,0.2,0.13,0.31,0.13s0.23-0.05,0.31-0.13l2.99-2.99c0.71-0.74,1.52-0.91,2.43-0.91 l-3.72-3.71c-1.17-1.17-3.07-1.17-4.24,0l-3.71,3.7C7.95,6.58,8.49,7.16,8.8,7.47z" />
        <path d="M21.11,9.85l-2.25-2.26H17.6c-0.54,0-1.08,0.22-1.45,0.61l-3,3c-0.28,0.28-0.65,0.42-1.02,0.42 c-0.36,0-0.74-0.15-1.02-0.42L8.09,8.17c-0.38-0.38-0.9-0.6-1.45-0.6H5.17l-2.29,2.3c-1.17,1.17-1.17,3.07,0,4.24l2.29,2.3h1.48 c0.54,0,1.06-0.22,1.45-0.6l3.02-3.02c0.28-0.28,0.65-0.42,1.02-0.42c0.37,0,0.74,0.14,1.02,0.42l3.01,3.01 c0.38,0.38,0.9,0.6,1.45,0.6h1.26l2.25-2.26C22.3,12.96,22.3,11.04,21.11,9.85z" />
      </svg>
    );
  }

  const Symbol = icons[name];
  return <Symbol size={size} strokeWidth={1.8} aria-hidden="true" />;
}
