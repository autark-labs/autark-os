import {
  Activity, AlarmClock, Archive, ArrowLeftRight, Bell, BookOpen, Bookmark, Boxes, Braces, Cable,
  CalendarCheck, ChartLine, ChefHat, CirclePlay, ClipboardList, CloudUpload, Code, Database, DatabaseZap,
  Dumbbell, FileCode, FileInput, FileText, FolderSync, GitBranch, Globe, Headphones, HeartPulse, House,
  Languages, LayoutDashboard, Library, Link, Mail, MessagesSquare, Music, Network, Notebook, Package,
  PanelsTopLeft, PencilRuler, Presentation, Radio, Rss, ScanSearch, Search, Send, Server, Share2, SquarePen,
  Timer, Tv, Wallet, Waypoints, Wrench, type LucideIcon,
} from 'lucide-react';

// Local pictograms keep browsing private, even when an image publisher is offline.
const icons: Record<string, LucideIcon> = {
  adminer: Database, 'apprise-api': Bell, bentopdf: FileText, clickahabit: CalendarCheck, convertx: ArrowLeftRight,
  cyberchef: ChefHat, dashy: LayoutDashboard, 'doocs-md': FileCode, drawdb: DatabaseZap, drawio: PencilRuler,
  etherpad: SquarePen, 'exercise-diary': Dumbbell, filecodebox: Archive, filezilla: FolderSync, firefox: Globe,
  fluffychat: MessagesSquare, gogs: GitBranch, gotenberg: FileInput, homebox: Boxes, homelists: ClipboardList,
  homer: House, httpbin: Braces, inflower: Wallet, influxdb: ChartLine, 'it-tools': Wrench, kroki: Waypoints,
  lazylibrarian: Library, libretranslate: Languages, lidarr: Music, lightalert: AlarmClock, linksaver: Bookmark,
  mailpit: Mail, medusa: Tv, miniboard: PanelsTopLeft, mstream: Headphones, mylar3: BookOpen, nzbhydra2: Search,
  ombi: Send, 'omni-tools': Wrench, openspeedtest: Timer, pairdrop: Share2, pgweb: Database, plantuml: Network,
  pushgateway: CloudUpload, raneto: Notebook, rediary: SquarePen, 'registry-ui': Server, 'rss-bridge': Rss,
  rsshub: Radio, searxng: Search, 'shlink-web-client': Link, sickgear: Tv, smokeping: Activity, 'swagger-editor': Code,
  'swagger-ui': Braces, synclounge: Radio, thunderbird: Mail, vlc: CirclePlay, 'watch-your-nuts': HeartPulse,
  wbo: Presentation, 'who-dat': ScanSearch, whoami: Cable,
};

export function RecipeIcon({ id }: { id: string }) {
  const Icon = Object.hasOwn(icons, id) ? icons[id] : Package;
  return <Icon aria-hidden className="size-3/5" strokeWidth={1.6} />;
}
