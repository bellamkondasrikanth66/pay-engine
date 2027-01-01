import {
  ArchiveIcon,
  BanIcon,
  BellIcon,
  BookOpenIcon,
  CircleCheckIcon,
  CreditCardIcon,
  FlaskConicalIcon,
  KeyRoundIcon,
  LandmarkIcon,
  LockIcon,
  type LucideIcon,
  RadioIcon,
  RefreshCwIcon,
  ScaleIcon,
  SearchIcon,
  SendIcon,
  ServerIcon,
  ShieldCheckIcon,
  Undo2Icon,
  UserSearchIcon,
  WalletIcon,
} from 'lucide-react';

/** The same thing has the same icon everywhere in the Simulation Lab. */
export const ICONS = {
  request: SendIcon,
  payment: CreditCardIcon,
  account: WalletIcon,
  fraud: ShieldCheckIcon,
  ledger: BookOpenIcon,
  kafka: RadioIcon,
  notification: BellIcon,
  recovery: RefreshCwIcon,
  reconciliation: ScaleIcon,
  lab: FlaskConicalIcon,
  key: KeyRoundIcon,
  lock: LockIcon,
  outbox: ArchiveIcon,
  review: UserSearchIcon,
  lookup: SearchIcon,
  funding: LandmarkIcon,
  refund: Undo2Icon,
  completed: CircleCheckIcon,
  rejected: BanIcon,
} satisfies Record<string, LucideIcon>;

const SERVICES: Record<string, LucideIcon> = {
  'Payment Service': ICONS.payment,
  'Account Service': ICONS.account,
  'Fraud Service': ICONS.fraud,
  'Ledger Service': ICONS.ledger,
  Kafka: ICONS.kafka,
  'Notification Service': ICONS.notification,
  'Reconciliation Service': ICONS.reconciliation,
  'Simulation Lab': ICONS.lab,
};

export const iconOfService = (service: string): LucideIcon => SERVICES[service] ?? ServerIcon;
