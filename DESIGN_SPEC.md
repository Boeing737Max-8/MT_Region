Thread-safety theo region cho Level, ServerLevel vÃ  neighbor update
Báº£n thá»‘ng nháº¥t, 26/11/2026. Há»£p nháº¥t báº£n nhÃ¡p 22/11 vá»›i cÆ¡ cháº¿ gá»™p má»›i: hÃºt chunk theo liÃªn káº¿t, hai má»©c NEAR vÃ  FAR. Viáº¿t tá»« trÃ­ nhá»› vá» mÃ£ Minecraft khoáº£ng 1.20.x (Mojang mapping). (ChÆ°a compile(Ä‘Ã£ complie) ), (chÆ°a cháº¡y(Ä‘Ã£ cháº¡y kiá»ƒm thá»­)), chÆ°a test Ä‘a luá»“ng!(váº«n chÆ°a test).
0. CÃ¡ch Ä‘á»c
Má»—i má»¥c mang má»™t nhÃ£n:
â€¢ [CHá»T] quyáº¿t Ä‘á»‹nh thiáº¿t káº¿ Ä‘Ã£ thá»‘ng nháº¥t.
â€¢ [GIáº¢ Äá»ŠNH] Ä‘iá»u tin lÃ  Ä‘Ãºng nhÆ°ng chÆ°a Ä‘á»‘i chiáº¿u vá»›i source hoáº·c chÆ°a Ä‘o, cáº§n kiá»ƒm chá»©ng.
â€¢ [Lá»–I] lá»—i Ä‘Ã£ biáº¿t, chÆ°a vÃ¡.
â€¢ [THIáº¾U] chÆ°a cÃ³ code.
Má»i háº±ng sá»‘ (4096, 256, 200000, 8, 15, 100, 40, 2048, 12000...) lÃ  giÃ¡ trá»‹ khá»Ÿi Ä‘iá»ƒm Ä‘oÃ¡n, chÆ°a Ä‘o.
Thuáº­t ngá»¯:
â€¢ Chá»§: thread Ä‘ang sá»Ÿ há»¯u má»™t region á»Ÿ thá»i Ä‘iá»ƒm Ä‘Ã³.
â€¢ Cáº¡nh: liÃªn káº¿t giá»¯a hai chunk, mang nhÃ£n NEAR hoáº·c FAR.
â€¢ Máº·t chÃ¬m: chunk chÆ°a cÃ³ cáº¡nh nÃ o, tá»± lÃ  region láº» 1 chunk.
â€¢ Máº·t ná»•i: chunk Ä‘Ã£ náº±m trong region cÃ³ cáº¡nh. Hai máº·t chá»‰ lÃ  hai tráº¡ng thÃ¡i cá»§a chunk, khÃ´ng pháº£i hai báº£ng riÃªng.
â€¢ Winner, loser: trong má»™t láº§n gá»™p, region cÃ³ id nhá» hÆ¡n lÃ  winner, region cÃ²n láº¡i lÃ  loser.
1. Má»¥c tiÃªu vÃ  Ä‘Ã¡nh Ä‘á»•i [CHá»T]
Má»¥c tiÃªu: mÃ´ hÃ¬nh má»™t region má»™t thread (kiá»ƒu Folia). Level, ServerLevel vÃ  neighbor update lÃ  nÆ¡i nhiá»u region cÃ¹ng cháº¡m vÃ o nÃªn pháº£i báº£o vá»‡. Mod váº«n load Ä‘Æ°á»£c (giá»¯ chá»¯ kÃ½ public). Region lÃ  táº­p chunk cÃ³ liÃªn káº¿t, khÃ´ng nháº¥t thiáº¿t liá»n khá»‘i.
Cháº¥p nháº­n (lÃ  cÃ¡i giÃ¡, khÃ´ng pháº£i bug)
KhÃ´ng cháº¥p nháº­n
TÃ­n hiá»‡u qua biÃªn trá»… vÃ i tick
Hai thread cÃ¹ng ghi má»™t block
Máº¥t thá»© tá»± update cá»§a vanilla (zero-tick, BUD, quasi-connectivity, farm dá»±a vÃ o thá»© tá»±)
Máº¥t task hoáº·c máº¥t update lÃ m linh kiá»‡n káº¹t tráº¡ng thÃ¡i
Äá»c vÆ°á»£t biÃªn tháº¥y giÃ¡ trá»‹ cÅ© má»™t tick
Block nhÃ¢n Ä‘Ã´i hoáº·c biáº¿n máº¥t (piston, explosion)
Piston, explosion vÆ°á»£t biÃªn bá»‹ hoÃ£n vÃ i tick hoáº·c tá»« chá»‘i
Crash, treo, OOM
Region gá»™p lá»›n kÃ©o vá» má»™t luá»“ng
Chunk trá» vÃ o region Ä‘Ã£ cháº¿t
Mod cÅ© khÃ´ng khai bÃ¡o liÃªn káº¿t FAR: thao tÃ¡c xa cá»§a nÃ³ rÆ¡i vá» post hoáº·c bá»‹ REFUSE
TÃ­n hiá»‡u redstone qua biÃªn khÃ´ng bao giá» Ä‘áº¿n nÆ¡i
Save chunk: ngoÃ i pháº¡m vi

2. MÃ´ hÃ¬nh ná»n [CHá»T]
â€¢ Trong má»™t region chá»‰ má»™t thread Ä‘á»c ghi, tuáº§n tá»±, khÃ´ng lock.
â€¢ Thao tÃ¡c cháº¡m ra ngoÃ i region chá»‰ cÃ³ ba Ä‘Æ°á»ng: (a) Ä‘á»c lock-free, cÃ³ thá»ƒ ra giÃ¡ trá»‹ cÅ© hoáº·c má»›i; (b) ghi qua hÃ ng Ä‘á»£i cá»§a chá»§ (post); (c) thao tÃ¡c nhiá»u block nguyÃªn tá»­ thÃ¬ gá»™p region trÆ°á»›c rá»“i má»›i cháº¡y (atomic).
â€¢ KhÃ´ng cÃ³ Ä‘Æ°á»ng thá»© tÆ°. KhÃ´ng chá» Ä‘á»“ng bá»™ giá»¯a cÃ¡c region (khÃ´ng future.get()).
â€¢ Region lÃ  táº­p chunk cá»™ng táº­p cáº¡nh. Gá»™p vÃ  tÃ¡ch lÃ  thao tÃ¡c trÃªn chunk vÃ  cáº¡nh, khÃ´ng phá»¥ thuá»™c khoáº£ng cÃ¡ch chunk.
â€¢ Vanilla thiáº¿t káº¿ cho má»™t server thread vÃ  gáº§n nhÆ° khÃ´ng lock; PalettedContainer cÃ³ ThreadingDetector chá»‰ Ä‘á»ƒ phÃ¡t hiá»‡n chá»© khÃ´ng cháº·n [GIáº¢ Äá»ŠNH].
â€¢ Dá»¯ liá»‡u block cá»§a chunk (palette, section) khÃ´ng bao giá» bá»‹ sao chÃ©p khi Ä‘á»•i chá»§; chá»‰ quyá»n sá»Ÿ há»¯u vÃ  dá»¯ liá»‡u tick (entity, ticker, scheduled tick, DIRTY, lá»‡nh chá») Ä‘Æ°á»£c chuyá»ƒn.
3. Kiáº¿n trÃºc ba táº§ng [CHá»T]
1.  Táº§ng 1, lÃµi sá»Ÿ há»¯u (RegionLinks, RegionSplit, ChunkIndex): tráº£ lá»i duy nháº¥t cÃ¢u há»i chunk nÃ y cá»§a region nÃ o; lo cáº¡nh, gá»™p, tÃ¡ch, gá»­i task.
2.  Táº§ng 2, cá»•ng RegionGate [CHá»T], cÃ¡c Ä‘á»™ng tá»«:
    â—¦ owns(pos): thread hiá»‡n táº¡i cÃ³ pháº£i chá»§ cá»§a pos khÃ´ng.
    â—¦ post(pos, task): gá»­i task cho chá»§ cá»§a pos, kÃ¨m gá»£i Ã½ gá»™p.
    â—¦ atomic(footprint): chá»‰ cháº¡y khi má»i chunk cá»§a footprint cÃ¹ng má»™t region; khÃ´ng thÃ¬ yÃªu cáº§u gá»™p rá»“i hoÃ£n.
    â—¦ declareLink, removeLink: API cho mod khai bÃ¡o liÃªn káº¿t FAR.
3.  Táº§ng 3, Ä‘iá»ƒm mÃ³c vÃ o Level, ServerLevel, NeighborUpdater, piston, explosion: má»—i Ä‘iá»ƒm chá»‰ khai bÃ¡o footprint rá»“i gá»i cá»•ng.
Nguá»“n sá»± tháº­t duy nháº¥t: ChunkIndex.regionOf(chunk) cá»™ng resolve. Ba giao diá»‡n engine rá»i ráº¡c Ä‘Ã£ viáº¿t nay quy vá» nguá»“n nÃ y [CHá»T]:
Giao diá»‡n cÅ©
Viá»‡c nÃ³ lÃ m
Chuyá»ƒn vá»
RegionEngine
owns, route theo region
ChunkIndex.regionOf, resolve, send
MergeApi
gá»™p theo yÃªu cáº§u
requestLink, declareLink (qua RegionGate)
RegionLocker
khÃ³a nhiá»u region cho piston
atomic(footprint)
Cáº£ ba file cÅ© bá»‹ xÃ³a, khÃ´ng giá»¯ lá»›p tÆ°Æ¡ng thÃ­ch vÃ¬ má»i chá»— gá»i náº±m trong code cá»§a chÃ­nh mÃ¬nh.
4. Táº§ng 1: lÃµi sá»Ÿ há»¯u
4.1 Cáº¥u trÃºc
Region cÃ³:
â€¢ id (tÄƒng Ä‘Æ¡n Ä‘iá»‡u, khÃ´ng tÃ¡i sá»­ dá»¥ng);
â€¢ forward (Ä‘Ã£ bá»‹ gá»™p, trá» tá»›i region cÃ³ id nhá» hÆ¡n);
â€¢ pendingForward (yÃªu cáº§u gá»™p, CAS tá»« null);
â€¢ gate (má»™t int nguyÃªn tá»­, xem 4.4.4);
â€¢ closed (inbox Ä‘Ã£ Ä‘Ã³ng);
â€¢ state (ACTIVE, CLOSING, DEAD; dÃ¹ng cho tripwire);
â€¢ inbox (hÃ ng Ä‘á»£i MPSC);
â€¢ chunkCount, nearCount, farCount;
â€¢ edges (cáº¡nh liÃªn káº¿t, lÆ°u theo chunk Ä‘á»ƒ Ä‘i cÃ¹ng chunk).
TABLE Ã¡nh xáº¡ id sang Region. Má»—i chunk giá»¯ má»™t tham chiáº¿u Region vÃ  cá» ready (xem 4.4.5). resolve(r) Ä‘i theo forward tá»›i gá»‘c, cÃ³ nÃ©n Ä‘Æ°á»ng Ä‘i. Má»i region, ká»ƒ cáº£ region máº·t chÃ¬m, vÃ o TABLE ngay khi sinh (id Ä‘Æ¡n Ä‘iá»‡u nÃªn khÃ´ng va cháº¡m; chi phÃ­ lÃ  má»™t má»¥c cho má»—i chunk Ä‘Ã£ táº£i) [CHá»T].
4.2 NÄƒm quy táº¯c cá»©ng [CHá»T]
1.  Task Ä‘á»‹a chá»‰ hÃ³a theo vá»‹ trÃ­ (chunk), khÃ´ng theo id hay object region. Má»—i láº§n gá»­i resolve láº¡i tá»« vá»‹ trÃ­. VÃ¬ váº­y Handoff pháº£i cÃ³ chunk().
2.  Id khÃ´ng bao giá» tÃ¡i sá»­ dá»¥ng.
3.  Thá»© tá»± kÃ­ch hoáº¡t gá»™p vÃ  tÃ¡ch lÃ  cá»‘ Ä‘á»‹nh (4.4, 4.5), khÃ´ng Ä‘á»•i.
4.  Gá»­i task: add trÆ°á»›c, Ä‘á»c closed sau.
5.  Gá»™p luÃ´n Ä‘i tá»« id lá»›n sang id nhá», nÃªn forward vÃ  pendingForward khÃ´ng bao giá» táº¡o vÃ²ng.
4.3 Giao thá»©c gá»­i task (send)
r = resolve(target)
loop:
  r.inbox.add(task)
  if !r.closed: return          // chá»§ hiá»‡n táº¡i sáº½ drain
  x = r.inbox.poll()            // inbox Ä‘Ã£ Ä‘Ã³ng: ai poll Ä‘Æ°á»£c thÃ¬ gá»­i láº¡i
  if x == null: return          // bÃªn khÃ¡c Ä‘Ã£ láº¥y vÃ  gá»­i láº¡i
  task = x; r = route(x)        // route theo chunk, khÃ´ng theo forward
Láº­p luáº­n (chÆ°a chá»©ng minh hÃ¬nh thá»©c, chÆ°a test): closed Ä‘Æ°á»£c ghi trÆ°á»›c láº§n drain cuá»‘i. Producer add sau láº§n drain cuá»‘i thÃ¬ Ä‘á»c closed sau add nÃªn tháº¥y true vÃ  tá»± poll. Producer add trÆ°á»›c thÃ¬ láº§n drain cuá»‘i láº¥y Ä‘Æ°á»£c. poll nguyÃªn tá»­ nÃªn má»—i task cÃ³ Ä‘Ãºng má»™t bÃªn xá»­ lÃ½.
Há»‡ quáº£ dÃ¹ng á»Ÿ 4.4.5: hai message cÃ¹ng gá»­i vÃ o má»™t inbox Ä‘Æ°á»£c drain theo Ä‘Ãºng thá»© tá»± add.
4.4 LiÃªn káº¿t vÃ  gá»™p [CHá»T]
4.4.1 NguyÃªn táº¯c vÃ  hai má»©c
ÄÆ¡n vá»‹ gá»™p lÃ  chunk. Chunk cÃ³ liÃªn káº¿t vá»›i má»™t region thÃ¬ bá»‹ hÃºt vÃ o region Ä‘Ã³, dÃ¹ xa bao nhiÃªu. Gá»™p khÃ´ng xÃ©t khoáº£ng cÃ¡ch; cÃ³ hai má»©c, khÃ¡c nhau á»Ÿ nguá»“n phÃ¡t hiá»‡n, tráº§n vÃ  cÃ¡ch nháº£.

NEAR (gá»™p cáº¡nh)
FAR (gá»™p xa)
Ã nghÄ©a
Hai chunk ká» nhau, ká»ƒ cáº£ chÃ©o
Hai chunk khÃ´ng ká», do mod ná»‘i
Nguá»“n
HÃ¬nh há»c: atomic(footprint), neighbor update, piston, explosion, fluid, entity qua biÃªn
Mod gá»i declareLink(posA, posB, kind)
Thá»i Ä‘iá»ƒm
Theo yÃªu cáº§u, hoáº·c gá»£i Ã½ khi route nhiá»u (má»¥c 5)
LÃºc mod khai bÃ¡o
Nháº£
Cáº¡nh idle quÃ¡ ngÆ°á»¡ng (4.5)
Chá»‰ khi mod gá»i removeLink hoáº·c má»™t Ä‘áº§u bá»‹ unload; idle chá»‰ sinh cáº£nh bÃ¡o
Tráº§n
4096 chunk má»—i region
256 chunk FAR má»—i region [GIáº¢ Äá»ŠNH, Ä‘o sau]
VÆ°á»£t tráº§n
atomic REFUSE; thao tÃ¡c Ä‘Æ¡n láº» váº«n post
declareLink tráº£ REFUSED, mod tá»± xá»­ lÃ½
Cáº£ hai má»©c dÃ¹ng chung má»™t cÆ¡ cháº¿ gá»™p. KhÃ¡c nhau chá»‰ á»Ÿ nhÃ£n cáº¡nh vÃ  chÃ­nh sÃ¡ch tráº§n, nháº£; lÃµi táº§ng 1 khÃ´ng viáº¿t hai láº§n.
declareLink cÃ³ tham sá»‘ kind: SAME_REGION (cáº§n cÃ¹ng region, nhÆ° dÃ¢y ná»‘i trá»±c tiáº¿p; táº¡o cáº¡nh FAR vÃ  gá»™p) hoáº·c LATE_OK (chá»‰ cáº§n Ä‘áº¿n nÆ¡i muá»™n vÃ i tick, nhÆ° teleport; khÃ´ng táº¡o cáº¡nh, chá»‰ dÃ¹ng post cÃ³ thá»© tá»±) [GIáº¢ Äá»ŠNH: cáº§n xÃ¡c nháº­n mod tháº­t thuá»™c loáº¡i nÃ o, má»¥c 12].
4.4.2 Cáº¡nh
Cáº¡nh = (chunkA, chunkB, má»©c, lastActive, owner náº¿u FAR). Cáº¡nh lÃ  lÃ½ do má»™t chunk xa cÃ²n náº±m trong region, vÃ  lÃ  dá»¯ liá»‡u Ä‘á»ƒ nháº£ chunk. Cáº¡nh lÆ°u theo chunk (má»¥c 13) nÃªn Ä‘i cÃ¹ng chunk khi gá»™p vÃ  tÃ¡ch. lastActive do chá»§ cáº­p nháº­t má»—i khi má»™t thao tÃ¡c tráº£i qua cáº£ hai Ä‘áº§u (neighbor update, atomic footprint). Cáº¡nh FAR Ä‘Æ°á»£c cáº­p nháº­t khi mod gá»i touch hoáº·c declareLink láº¡i.
Cáº¡nh Ä‘ang chá» gá»™p (chÆ°a cÃ¹ng region) khÃ´ng náº±m trong edges cá»§a ai: nÃ³ lÃ  message AddEdge gá»­i vÃ o inbox cá»§a loser, loser nháº­n á»Ÿ drainInbox rá»“i chuyá»ƒn cÃ¹ng batch khi activate.
4.4.3 requestLink(c, R, má»©c)
Tá»©c thá»i, má»i thread gá»i Ä‘Æ°á»£c, khÃ´ng chá», khÃ´ng xÃ©t khoáº£ng cÃ¡ch.
1.  resolve hai Ä‘áº§u tá»›i gá»‘c: L (id lá»›n, loser) vÃ  W (id nhá», winner). Náº¿u L == W chá»‰ ghi thÃªm cáº¡nh.
2.  Kiá»ƒm tra tráº§n theo má»©c (chunkCount hai bÃªn cá»™ng láº¡i, Ä‘á»c khÃ´ng Ä‘á»“ng bá»™ nÃªn cÃ³ thá»ƒ vÆ°á»£t nháº¹ [GIáº¢ Äá»ŠNH]). VÆ°á»£t tráº§n thÃ¬ tá»« chá»‘i.
3.  W.tryAcquireIncoming() (4.4.4). Tháº¥t báº¡i vÃ¬ W Ä‘ang Ä‘Ã³ng: resolve láº¡i; náº¿u W Ä‘ang tÃ¡ch thÃ¬ tráº£ RETRY_LATER.
4.  CAS L.pendingForward tá»« null sang W. Náº¿u L Ä‘Ã£ cÃ³ pendingForward = P khÃ¡c W: nháº£ incoming vá»«a láº¥y vÃ  chuyá»ƒn thÃ nh requestLink giá»¯a P vÃ  W (cáº£ hai resolve láº¡i tá»›i gá»‘c). Náº¿u P == W: chá»‰ ghi cáº¡nh.
5.  Gá»­i AddEdge vÃ o inbox cá»§a L vÃ  Ä‘Ã¡nh dáº¥u L cáº§n Ä‘Æ°á»£c scheduler tick á»Ÿ lÆ°á»£t tá»›i.
Má»—i láº§n chuyá»ƒn bÆ°á»›c 4 lÃ m id loser giáº£m, nÃªn há»¯u háº¡n.
4.4.4 Gate: chá»‘ng gá»™p vÃ  tÃ¡ch cháº¡m nhau
gate lÃ  má»™t int nguyÃªn tá»­: n â‰¥ 0 lÃ  sá»‘ yÃªu cáº§u gá»™p Ä‘ang chá» vÃ o region nÃ y; âˆ’1 lÃ  Ä‘Ã£ vÃ o tráº¡ng thÃ¡i Ä‘Ã³ng.
â€¢ tryAcquireIncoming: CAS n â†’ n+1 chá»‰ khi n â‰¥ 0.
â€¢ release: giáº£m 1 sau khi activate cá»§a loser xong.
â€¢ tryBeginClose: CAS 0 â†’ âˆ’1, dÃ¹ng cho cáº£ gá»™p (loser tá»± Ä‘Ã³ng) láº«n tÃ¡ch (cha tá»± Ä‘Ã³ng).
VÃ¬ cáº£ hai Ä‘Æ°á»ng Ä‘Ã³ng Ä‘á»u cáº§n gate báº±ng 0, vÃ  má»i yÃªu cáº§u Ä‘áº¿n Ä‘á»u tÄƒng gate trÆ°á»›c khi há»©a vá»›i loser, nÃªn khÃ´ng cÃ²n khoáº£ng há»Ÿ "winner bá»‹ tÃ¡ch ngay lÃºc loser sáº¯p gá»™p vÃ o" (lá»—i 1) vÃ  region Ä‘ang chá» nháº­n loser khÃ´ng tá»± gá»™p Ä‘i chá»— khÃ¡c (chuá»—i A, B, C). Náº¿u cÃ³ thá»ƒ xáº£y ra báº¿ táº¯c chá» nhau thÃ¬ má»—i vÃ²ng chá» Ä‘á»u Ä‘i tá»« id lá»›n sang id nhá» nÃªn khÃ´ng táº¡o vÃ²ng; Ä‘á»™ trá»… tá»‘i Ä‘a lÃ  Ä‘á»™ dÃ i chuá»—i tick [GIáº¢ Äá»ŠNH, cáº§n stress test].
4.4.5 activate (loser tá»± lÃ m, á»Ÿ Ä‘áº§u tick)
Chá»‰ loser cháº¡y, trÃªn thread cá»§a chÃ­nh nÃ³, nÃªn khÃ´ng bao giá» cÃ³ hai chá»§. Äiá»u kiá»‡n: L.pendingForward = W khÃ¡c null.
1.  L.tryBeginClose(). Tháº¥t báº¡i (cÃ²n region khÃ¡c Ä‘ang chá» gá»™p vÃ o L): hoÃ£n sang tick sau, L váº«n lÃ  chá»§ bÃ¬nh thÆ°á»ng. ÄÃ¢y lÃ  quy táº¯c "gá»™p theo thá»© tá»± tá»« lÃ¡ vá» gá»‘c".
2.  Ná»™p dá»¯ liá»‡u: dá»±ng batch AbsorbBatch gá»“m dá»¯ liá»‡u tick cá»§a má»i chunk cá»§a L (entity, block entity ticker, scheduled tick, DIRTY, lá»‡nh chá», cáº¡nh, AddEdge Ä‘ang chá») rá»“i add vÃ o inbox cá»§a W báº±ng giao thá»©c send. Dá»¯ liá»‡u block khÃ´ng Ä‘Æ°á»£c sao chÃ©p.
3.  Repoint má»i chunk cá»§a L sang W, Ä‘Ã¡nh cá» ready = false.
4.  Publish L.forward = W.
5.  L.closed = true; state = CLOSING.
6.  Drain láº§n cuá»‘i inbox cá»§a L, gá»­i láº¡i theo vá»‹ trÃ­.
7.  XÃ³a L khá»i TABLE; state = DEAD; W.release().
W nháº­n á»Ÿ drainInbox (6.3): Ã¡p batch, Ä‘áº·t ready = true cho cÃ¡c chunk cá»§a L, cá»™ng chunkCount, nearCount, farCount.
VÃ¬ sao an toÃ n khi W Ä‘ang tick á»Ÿ thread khÃ¡c. Batch Ä‘Æ°á»£c add vÃ o inbox W trÆ°á»›c khi repoint (bÆ°á»›c 1 trÆ°á»›c 2). Producer nÃ o resolve ra W sau repoint thÃ¬ add sau batch, nÃªn theo thá»© tá»± FIFO cá»§a inbox, W luÃ´n Ã¡p batch trÆ°á»›c má»i task nháº¯m vÃ o cÃ¡c chunk Ä‘Ã³. Trong khoáº£ng giá»¯a repoint vÃ  lÃºc W Ã¡p batch, owns(pos) tráº£ false cho chunk chÆ°a ready, nÃªn W khÃ´ng tá»± ghi vÃ o chunk Ä‘Ã³ mÃ  post vÃ o inbox cá»§a chÃ­nh nÃ³. L khÃ´ng cÃ²n tick sau bÆ°á»›c 0 nÃªn khÃ´ng cÃ³ hai bÃªn cÃ¹ng ghi. Chá»‰ cáº§n má»™t láº§n nhÃ¬n tháº¥y ready = true lÃ  chá»§ W Ä‘Æ°á»£c quyá»n ghi.
BÆ°á»›c
Chá»§ ghi dá»¯ liá»‡u tick
Task má»›i nháº¯m vÃ o chunk cá»§a L Ä‘i Ä‘Ã¢u
trÆ°á»›c 2
L
inbox cá»§a L
2 Ä‘áº¿n lÃºc W Ã¡p batch
khÃ´ng ai (ready = false)
inbox cá»§a W, xáº¿p sau batch
sau khi W Ã¡p batch
W
inbox cá»§a W
4.4.6 Nhiá»u loser vÃ  chuá»—i A, B, C
â€¢ Nhiá»u loser cÃ¹ng má»™t winner: má»—i loser giá»¯ má»™t Ä‘Æ¡n vá»‹ gate cá»§a W vÃ  activate Ä‘á»™c láº­p; thá»© tá»± giá»¯a chÃºng khÃ´ng quan trá»ng.
â€¢ Chuá»—i C â†’ B â†’ A (id C > B > A): C giá»¯ gate cá»§a B, B giá»¯ gate cá»§a A. B khÃ´ng Ä‘Ã³ng Ä‘Æ°á»£c trong lÃºc C chÆ°a xong (bÆ°á»›c 0), nÃªn C gá»™p vÃ o B xong rá»“i B má»›i gá»™p vÃ o A mang theo dá»¯ liá»‡u cá»§a C. KhÃ´ng bao giá» cÃ³ chunk trá» vÃ o region Ä‘Ã£ Ä‘Ã³ng, vÃ¬ forward chá»‰ publish sau khi batch Ä‘Ã£ náº±m trong inbox winner.
â€¢ Hai region yÃªu cáº§u nhau cÃ¹ng lÃºc: chá»‰ cÃ³ má»™t chiá»u há»£p lá»‡ (id lá»›n sang id nhá»), chiá»u kia thÃ nh thao tÃ¡c cáº¡nh.
â€¢ Tráº§n 4096: gá»™p vÆ°á»£t tráº§n bá»‹ tá»« chá»‘i á»Ÿ bÆ°á»›c 2 cá»§a requestLink; khÃ´ng bao giá» Ä‘á»ƒ lá»­ng giá»¯a chá»«ng.
4.4.7 Chunk Ä‘Ã£ á»Ÿ region ná»•i khÃ¡c
Chunk c thuá»™c region R2 cÃ³ liÃªn káº¿t má»›i vá»›i R: gá»™p cáº£ hai region theo 4.4.3 (khÃ´ng rÃºt riÃªng c, vÃ¬ sáº½ xÃ© R2). RÃºt riÃªng chunk Ä‘á»ƒ R2 tá»± tÃ¡ch pháº§n cÃ²n láº¡i lÃ  phÆ°Æ¡ng Ã¡n thay tháº¿ [GIáº¢ Äá»ŠNH, má»¥c 12]. Khi c á»Ÿ máº·t chÃ¬m, hÃºt tháº³ng: loser lÃ  region 1 chunk cháº¡y Ä‘Ãºng 4.4.5.
4.5 Nháº£ vÃ  tÃ¡ch [CHá»T]
TÃ¡ch vÃ  nháº£ lÃ  cÃ¹ng má»™t thao tÃ¡c á»Ÿ cuá»‘i tick, do chá»§ lÃ m.
Cáº¡nh háº¿t háº¡n. Cáº¡nh NEAR háº¿t háº¡n khi lastActive khÃ´ng Ä‘á»•i 15 tick, inbox rá»—ng, khÃ´ng cÃ³ viá»‡c chá» trong 40 tick tá»›i (scheduled tick, ticker chá»), vÃ  cáº¡nh Ä‘Ã£ sá»‘ng tá»‘i thiá»ƒu 100 tick. Má»¥c Ä‘Ã­ch cá»§a 40 tick: mÃ¡y redstone chu ká»³ dÃ i khÃ´ng bá»‹ coi lÃ  idle giá»¯a hai xung. Cáº¡nh FAR khÃ´ng háº¿t háº¡n do idle: sau 12000 tick khÃ´ng hoáº¡t Ä‘á»™ng chá»‰ ghi tripwire, khÃ´ng tá»± nháº£ vÃ¬ cÃ³ thá»ƒ phÃ¡ mod. FAR háº¿t háº¡n khi removeLink hoáº·c khi má»™t Ä‘áº§u bá»‹ unload (unload chunk lÃ  tráº¡ng thÃ¡i toÃ n cá»¥c, má»¥c 6.3).
Äiá»u kiá»‡n tÃ¡ch. Bá» cÃ¡c cáº¡nh háº¿t háº¡n mÃ  region Ä‘á»©t thÃ nh nhiá»u thÃ nh pháº§n liÃªn thÃ´ng thÃ¬ tÃ¡ch theo thÃ nh pháº§n; chunk Ä‘Æ¡n Ä‘á»™c rÆ¡i vá» máº·t chÃ¬m vá»›i id má»›i. Chá»‰ tÃ¡ch khi gate == 0, pendingForward == null, vÃ  region Ä‘Ã£ giá»¯ tá»‘i thiá»ƒu 100 tick tá»« lÃºc ra Ä‘á»i.
Thá»© tá»± (chá»§ lÃ m, cuá»‘i tick):
1.  tryBeginClose() trÃªn cha; tháº¥t báº¡i thÃ¬ hoÃ£n.
2.  Táº¡o con (id má»›i, chÆ°a ai tick).
3.  Chia dá»¯ liá»‡u theo chunk báº±ng takeChunks (Ä‘á»‘i á»©ng vá»›i putChunks á»Ÿ gá»™p).
4.  Repoint chunk sang con, ready = true (cha lÃ  chá»§ cuá»‘i cÃ¹ng nÃªn khÃ´ng cáº§n chá»).
5.  closed = true, state = CLOSING.
6.  Drain láº§n cuá»‘i, gá»­i láº¡i theo vá»‹ trÃ­.
7.  XÃ³a cha khá»i TABLE.
8.  Giao con cho scheduler, cuá»‘i cÃ¹ng.
KhÃ´ng dÃ¹ng partitioner theo khoáº£ng cÃ¡ch hay merge radius ná»¯a; thrash chá»‰ cÃ²n do cáº¡nh sinh rá»“i cháº¿t liÃªn tá»¥c. Chá»‘ng thrash: cáº·p chunk vá»«a nháº£ bá»‹ cháº·n requestLink má»©c NEAR trong N tick [GIáº¢ Äá»ŠNH, N Ä‘o sau]. FAR khÃ´ng cáº§n cá»­a sá»• vÃ¬ cÃ³ removeLink tÆ°á»ng minh.
4.6 Bá»‘n nÆ¡i key cÅ© cÃ³ thá»ƒ sá»‘ng sÃ³t
NÆ¡i
Háº­u quáº£
CÃ¡ch dá»n
Chunk váº«n trá» region cÅ©
Äá»c ra region cháº¿t
repoint (4.4.5 bÆ°á»›c 2, 4.5 bÆ°á»›c 4)
Báº£ng id
Tra ra region cháº¿t
XÃ³a khá»i TABLE
Task trong inbox hoáº·c Ä‘ang bay
Máº¥t task
Giao thá»©c 4.3
Id bá»‹ cáº¥p láº¡i
Task trá» nháº§m region má»›i
Id Ä‘Æ¡n Ä‘iá»‡u
4.7 MÃ¡y tráº¡ng thÃ¡i vÃ  báº¥t biáº¿n
Tráº¡ng thÃ¡i region: ACTIVE (cÃ³ thá»ƒ mang pendingForward) â†’ CLOSING (gate = âˆ’1, Ä‘Ã£ closed) â†’ DEAD (Ä‘Ã£ ra khá»i TABLE). Thread khÃ´ng pháº£i chá»§ cháº¡m vÃ o region CLOSING hoáº·c DEAD thÃ¬ tripwire ghi log kÃ¨m stack trace.
Báº¥t biáº¿n cáº§n kiá»ƒm chá»©ng:
â€¢ I1: má»—i chunk cÃ³ Ä‘Ãºng má»™t chá»§ táº¡i má»i thá»i Ä‘iá»ƒm (chunk chÆ°a ready thÃ¬ chá»§ ghi dá»¯ liá»‡u tick lÃ  khÃ´ng ai, nhÆ°ng khÃ´ng ai khÃ¡c ghi).
â€¢ I2: tá»•ng task gá»­i báº±ng tá»•ng task Ä‘Æ°á»£c xá»­ lÃ½ (khÃ´ng máº¥t, khÃ´ng cháº¡y hai láº§n).
â€¢ I3: khÃ´ng chunk nÃ o trá» vÃ o region DEAD.
â€¢ I4: khÃ´ng thread nÃ o ngoÃ i chá»§ tick hoáº·c ghi vÃ o region.
â€¢ I5: sau gá»™p hoáº·c tÃ¡ch, verifyGone / verifySplitGone tráº£ null.
â€¢ I6: chunk máº·t chÃ¬m thuá»™c region Ä‘Ãºng 1 chunk vÃ  khÃ´ng cÃ³ cáº¡nh.
â€¢ I7: má»i cáº¡nh trong edges cÃ³ hai Ä‘áº§u cÃ¹ng má»™t region (cáº¡nh Ä‘ang chá» gá»™p chá»‰ tá»“n táº¡i dÆ°á»›i dáº¡ng AddEdge).
â€¢ I8: má»i chunk cá»§a region cÃ³ Ã­t nháº¥t 1 cáº¡nh, trá»« region 1 chunk.
â€¢ I9: má»i cáº¡nh FAR cÃ³ owner há»£p lá»‡ vÃ  Ä‘Æ°á»£c tÃ­nh vÃ o farCount.
â€¢ I10: gate â‰¥ 0 báº±ng Ä‘Ãºng sá»‘ yÃªu cáº§u gá»™p Ä‘ang chá»; gate = âˆ’1 chá»‰ khi region CLOSING hoáº·c DEAD.
â€¢ I11: forward vÃ  pendingForward luÃ´n trá» tá»›i id nhá» hÆ¡n.
5. Táº§ng 2: cá»•ng [CHá»T]
Loáº¡i
VÃ­ dá»¥
CÃ¡ch xá»­ lÃ½
ÄÆ¡n láº»
neighbor update, shape update, fluid, falling block, entity qua biÃªn
post ngay (Ä‘áº£m báº£o Ä‘áº¿n nÆ¡i) cá»™ng gá»£i Ã½ gá»™p (chá»‰ lÃ  tá»‘i Æ°u)
NguyÃªn tá»­
piston, explosion, fill, clone, Ä‘áº·t structure
atomic: gá»™p xong má»›i cháº¡y
LiÃªn káº¿t mod
wireless redstone, chunk loader ná»‘i
declareLink, removeLink (kind SAME_REGION hoáº·c LATE_OK)
atomic(footprint) tráº£ RUN, RETRY_LATER hoáº·c REFUSE. KhÃ¡c region thÃ¬ requestLink(NEAR) rá»“i RETRY_LATER; quÃ¡ 40 láº§n thá»­ thÃ¬ REFUSE (khÃ´ng cháº¡y, khÃ´ng há»ng dá»¯ liá»‡u). Bá»™ Ä‘áº¿m láº§n thá»­ cÃ³ tráº§n 65536 má»¥c. requestLink khÃ´ng bao giá» chá». Atomic chá»‰ tráº£ RUN khi má»i chunk cá»§a footprint ready vÃ  cÃ¹ng má»™t region.
Gá»£i Ã½ gá»™p cho thao tÃ¡c Ä‘Æ¡n láº» [CHá»T]: má»—i thread giá»¯ má»™t map open-addressing khÃ³a long (cáº·p id nhá», id lá»›n Ä‘Ã³ng gÃ³i) Ä‘áº¿m sá»‘ láº§n route trong cá»­a sá»• 200 tick [GIáº¢ Äá»ŠNH]. Khi má»™t cáº·p vÆ°á»£t 64 láº§n trong cá»­a sá»• thÃ¬ gá»i requestLink(NEAR) má»™t láº§n rá»“i Ä‘áº·t cá» Ä‘Ã£-gá»£i-Ã½ cho cáº·p Ä‘Ã³ Ä‘áº¿n háº¿t cá»­a sá»•; cáº·p Ä‘ang bá»‹ cháº·n chá»‘ng thrash (4.5) thÃ¬ khÃ´ng gá»£i Ã½. Cuá»‘i cá»­a sá»• map Ä‘Æ°á»£c xÃ³a; map tá»‘i Ä‘a 1024 má»¥c, Ä‘áº§y thÃ¬ bá» qua cáº·p má»›i (chá»‰ máº¥t pháº§n tá»‘i Æ°u, khÃ´ng máº¥t task). Gá»™p váº«n bá»‹ cháº·n tráº§n 4096 chunk: vÆ°á»£t tráº§n thÃ¬ atomic bá»‹ REFUSE, thao tÃ¡c Ä‘Æ¡n láº» váº«n cháº¡y báº±ng post.
Chá»¯ kÃ½ cá»§a cá»•ng (RegionGate.java) [CHá»T]:
boolean owns(long chunkPos);                  // lÃ  chá»§ cá»§a chunk vÃ  chunk Ä‘Ã£ ready
void post(long chunkPos, Handoff task);       // send (4.3), kÃ¨m Ä‘áº¿m gá»£i Ã½ gá»™p
Result atomic(long[] footprintChunks);        // RUN | RETRY_LATER | REFUSE
LinkResult declareLink(long a, long b, Kind kind, Object owner); // OK | OK_SOFT | REFUSED | RETRY_LATER
void removeLink(long a, long b, Object owner);
void touchLink(long a, long b, Object owner); // cáº­p nháº­t lastActive cá»§a cáº¡nh FAR
owns khÃ´ng bao giá» chá»: chá»‰ Ä‘á»c chunk.region vÃ  chunk.ready rá»“i so vá»›i region cá»§a thread hiá»‡n táº¡i.
declareLink tráº£ OK, OK_SOFT (kind LATE_OK), REFUSED (vÆ°á»£t tráº§n FAR) hoáº·c RETRY_LATER (winner Ä‘ang tÃ¡ch). removeLink khÃ´ng bao giá» chá».
6. Táº§ng 3: Ä‘iá»ƒm mÃ³c
6.1 Neighbor update
â€¢ Thay Level.neighborUpdater báº±ng RegionNeighborUpdater (mixin cuá»‘i constructor) [GIáº¢ Äá»ŠNH: tÃªn field, final, constructor].
â€¢ Tráº¡ng thÃ¡i cá»§a CollectingNeighborUpdater (stack, count) theo thread (ThreadLocal) [GIáº¢ Äá»ŠNH: stack rá»—ng khi chuá»—i update káº¿t thÃºc].
â€¢ Äiá»ƒm vÃ o: hai overload neighborChanged, shapeUpdate, updateNeighborsAtExceptFromFacing (bung thÃ nh 6 hÆ°á»›ng Ä‘á»ƒ má»—i hÆ°á»›ng route theo chá»§ riÃªng).
â€¢ KhÃ¡c chá»§, hoáº·c chunk Ä‘Ã­ch chÆ°a ready: post sang chá»§ cá»§a target, Ä‘á»c láº¡i BlockState khi cháº¡y (khÃ´ng dÃ¹ng báº£n Ä‘Ã£ capture).
â€¢ Chá»‘ng ping-pong: tá»‘i Ä‘a 8 hop, tÃ­nh trÃªn tá»«ng lá»‡nh trong NeighborCommandBuffer. Chá»‘ng phÃ¬nh: tá»‘i Ä‘a 200000 lá»‡nh chá» má»—i region, Ä‘áº¿m trÃªn buffer cá»§a chÃ­nh region Ä‘Ã³ nÃªn chá»‰ thread chá»§ cháº¡m vÃ o.
â€¢ DIRTY, khÃ´ng bá» task [CHá»T]: lá»‡nh vÆ°á»£t hop hoáº·c gáº·p buffer Ä‘áº§y khÃ´ng cháº¡y tiáº¿p vÃ  khÃ´ng bá»‹ bá»; thay vÃ o Ä‘Ã³ ghi vá»‹ trÃ­ Ä‘Ã­ch (khÃ´ng ghi lá»‡nh) vÃ o DIRTY.
    â—¦ ÄÃ­ch thuá»™c region mÃ¬nh vÃ  chunk Ä‘Ã£ ready: ghi tháº³ng vÃ o DirtySet cá»§a region.
    â—¦ ÄÃ­ch thuá»™c region khÃ¡c: thread gom vÃ o má»™t bá»™ gom theo chunk Ä‘Ã­ch, cuá»‘i tick gá»­i má»—i chunk Ä‘Ã­ch má»™t message DirtyBatch(chunk, long[] vá»‹ trÃ­) qua send. Inbox nháº­n tá»‘i Ä‘a má»™t message má»—i chunk má»—i tick má»—i nguá»“n nÃªn khÃ´ng phÃ¬nh theo sá»‘ vá»‹ trÃ­; message Ä‘á»‹a chá»‰ hÃ³a theo chunk nÃªn Ä‘Ãºng cáº£ khi region gá»™p hoáº·c tÃ¡ch giá»¯a chá»«ng (quy táº¯c 1 cá»§a 4.2). Chá»§ nháº­n á»Ÿ drainInbox rá»“i ghi vÃ o DirtySet.
â€¢ DirtySet lÃ  LongOpenHashSet thuá»™c tá»«ng region, nhÃ³m theo chunk (ChunkGroup, má»¥c 13) nÃªn Ä‘i cÃ¹ng chunk khi gá»™p (putChunks) vÃ  tÃ¡ch (takeChunks). Vá»‹ trÃ­ trÃ¹ng tá»± gá»™p láº¡i.
â€¢ drainDirty (bÆ°á»›c 3 cá»§a vÃ²ng tick, 6.3): má»—i tick láº¥y tá»‘i Ä‘a 2048 vá»‹ trÃ­ cá»§a cÃ¡c chunk Ä‘Ã£ ready, Ä‘á»c láº¡i BlockState rá»“i cháº¡y neighborChanged nhÆ° má»™t lá»‡nh má»›i vá»›i hop = 0. Pháº§n cÃ²n láº¡i á»Ÿ láº¡i cho tick sau, nÃªn khÃ´ng máº¥t update; chá»‰ máº¥t thá»© tá»± (Ä‘Ã£ cháº¥p nháº­n á»Ÿ má»¥c 1).
â€¢ DirtySet khÃ¡c rá»—ng Ä‘Æ°á»£c tÃ­nh lÃ  viá»‡c chá»: region khÃ´ng idle vÃ  cÃ¡c cáº¡nh cá»§a nÃ³ khÃ´ng háº¿t háº¡n (4.5).
â€¢ Metric DIRTY_SIZE vÃ  DIRTY_AGE (sá»‘ tick vá»‹ trÃ­ cÅ© nháº¥t pháº£i chá»): DIRTY_AGE tÄƒng liÃªn tá»¥c nghÄ©a lÃ  tráº§n 2048 quÃ¡ tháº¥p so vá»›i táº£i.
â€¢ ÄÆ°á»ng khÃ´ng Ä‘i qua cá»•ng: gá»i tháº³ng NeighborUpdater.executeUpdate / executeShapeUpdate chá»‰ há»£p lá»‡ khi level lÃ  WorldGenRegion (worldgen cháº¡y trÃªn ProtoChunk, chÆ°a thuá»™c region nÃ o); gá»i tá»« nÆ¡i khÃ¡c thÃ¬ tripwire [GIáº¢ Äá»ŠNH: cáº§n grep Ä‘á»ƒ láº¥y danh sÃ¡ch Ä‘iá»ƒm gá»i].
6.2 Level
â€¢ Cá»•ng ghi [CHá»T]: má»i Ä‘Æ°á»ng ghi vÃ o chunk (setBlock, setBlockEntity, removeBlockEntity, addBlockEntityTicker, vÃ  LevelChunk.setBlockState khi bá»‹ gá»i tháº³ng) báº¯t Ä‘áº§u báº±ng owns(pos).
    â—¦ owns true: cháº¡y Ä‘Æ°á»ng vanilla.
    â—¦ owns false, má»™t block: post lá»‡nh ghi rá»“i tráº£ vá» ngay. setBlock tráº£ true nghÄ©a lÃ  Ä‘Ã£ nháº­n, chÆ°a cháº¯c Ä‘Ã£ Ä‘á»•i; khi chá»§ cháº¡y lá»‡nh nÃ³ kiá»ƒm tra láº¡i BlockState hiá»‡n táº¡i vÃ  bá» lá»‡nh náº¿u Ä‘Ã£ vÃ´ nghÄ©a. NÆ¡i cáº§n káº¿t quáº£ tháº­t (piston, explosion, fill, clone) dÃ¹ng atomic, khÃ´ng dÃ¹ng setBlock chÃ©o biÃªn.
    â—¦ owns false, nhiá»u block: atomic(footprint).
    â—¦ Metric CROSS_SETBLOCK theo nguá»“n gá»i: nÆ¡i nÃ o chÃ©o biÃªn liÃªn tá»¥c lÃ  á»©ng viÃªn cho declareLink.
â€¢ getBlockState lock-free: táº¯t ThreadingDetector trong PalettedContainer.acquire/release; field data volatile; reader Ä‘á»c data má»™t láº§n vÃ o biáº¿n cá»¥c bá»™; writer resize báº±ng cÃ¡ch táº¡o Data má»›i rá»“i gÃ¡n má»™t phÃ¡t [GIáº¢ Äá»ŠNH vá» cáº¥u trÃºc ná»™i bá»™, cáº§n Ä‘á»c source].
â€¢ Block entity: map block entity cá»§a chunk Ä‘á»•i sang ConcurrentHashMap, lÃ  ngoáº¡i lá»‡ duy nháº¥t cá»§a quy táº¯c 13.1 vÃ¬ nÃ³ náº±m trÃªn Ä‘Æ°á»ng Ä‘á»c lock-free (2a) [GIáº¢ Äá»ŠNH: field Ä‘á»•i Ä‘Æ°á»£c kiá»ƒu, khÃ´ng lÆ°u null]. Entity khÃ´ng Ä‘á»c lock-free chÃ©o biÃªn: truy váº¥n entity chá»‰ tháº¥y entity cá»§a region mÃ¬nh; chá»— cáº§n tháº¥y cáº£ hai phÃ­a (piston, explosion) Ä‘Ã£ dÃ¹ng atomic.
â€¢ Tráº¡ng thÃ¡i toÃ n cá»¥c [CHá»T]: má»™t thread global lÃ  nÆ¡i ghi duy nháº¥t cá»§a rainLevel, thunderLevel, skyDarken, game time vÃ  day time (volatile hoáº·c atomic, region khÃ¡c chá»‰ Ä‘á»c). players, spawners, scoreboard, map data dÃ¹ng CopyOnWriteArrayList hoáº·c ConcurrentHashMap (ghi hiáº¿m, Ä‘á»c nhiá»u). Game rule, difficulty vÃ  cÃ i Ä‘áº·t ghi hiáº¿m khÃ¡c náº±m trong má»™t object báº¥t biáº¿n GlobalSettings giá»¯ á»Ÿ field volatile: ngÆ°á»i ghi láº¥y má»™t ReentrantLock cáº¥p level, sao chÃ©p, sá»­a báº£n sao rá»“i gÃ¡n má»™t phÃ¡t; ngÆ°á»i Ä‘á»c khÃ´ng lock.
â€¢ KhÃ´ng Ä‘á»•i blockEntityTickers sang CopyOnWriteArrayList náº¿u vÃ²ng tick cÃ²n dÃ¹ng iterator.remove() [GIáº¢ Äá»ŠNH].
â€¢ ConcurrentHashMap cáº¥m key vÃ  value null: kiá»ƒm tra trÆ°á»›c khi Ä‘á»•i báº¥t ká»³ map nÃ o.
6.3 ServerLevel
â€¢ Entity [CHá»T]: addFreshEntity vá»›i pos thuá»™c region khÃ¡c thÃ¬ post. Entity Ä‘á»•i chunk sang region khÃ¡c (EntityHandoff): chá»§ cÅ© gá»¡ entity khá»i máº£ng tick nhÆ°ng giá»¯ nguyÃªn má»¥c cá»§a nÃ³ trong chá»‰ má»¥c UUID toÃ n cá»¥c (ConcurrentHashMap UUID sang Entity, chá»‰ chá»§ ghi), rá»“i post EntityHandoff(chunk má»›i, entity) cho chá»§ má»›i; chá»§ má»›i thÃªm entity vÃ o máº£ng tick á»Ÿ drainInbox vÃ  tick nÃ³ tá»« tick sau. VÃ¬ má»¥c UUID khÃ´ng bá»‹ xÃ³a trong lÃºc chuyá»ƒn, addFreshEntity trÃ¹ng UUID bá»‹ tá»« chá»‘i nhÆ° vanilla: entity khÃ´ng bao giá» tá»“n táº¡i á»Ÿ hai nÆ¡i, vÃ  chá»‰ váº¯ng khá»i máº£ng tick tá»‘i Ä‘a má»™t tick.
â€¢ Chunk load, unload vÃ  ticket [CHá»T]: má»™t thread chunk-system lÃ  nÆ¡i ghi duy nháº¥t cá»§a báº£ng chunk vÃ  ticket; thread region chá»‰ gá»­i yÃªu cáº§u qua hÃ ng Ä‘á»£i, khÃ´ng chá».
    â—¦ Load: chunk-system táº¡o chunk, Ä‘áº·t ready = true, táº¡o region 1 chunk (máº·t chÃ¬m, id má»›i) vÃ  giao scheduler.
    â—¦ Unload: chunk-system post UnloadRequest(chunk) cho chá»§. Chá»§ á»Ÿ drainInbox gá»¡ má»i cáº¡nh cá»§a chunk (cáº¡nh FAR thÃ¬ gá»i callback onLinkLost cá»§a owner mod), takeChunks chunk Ä‘Ã³ ra khá»i region rá»“i bÃ¡o láº¡i chunk-system; chunk-system má»›i lÆ°u vÃ  xÃ³a. Gá»¡ cáº¡nh cÃ³ thá»ƒ lÃ m region Ä‘á»©t, xá»­ lÃ½ báº±ng tÃ¡ch á»Ÿ endOfTick (4.5).
â€¢ VÃ²ng tick cá»§a má»—i region, thá»© tá»± báº¯t buá»™c:
    1.  activate(self) (4.4.5); náº¿u Ä‘Ã£ bá»‹ gá»™p thÃ¬ dá»«ng.
    2.  drainInbox(self): Ã¡p AbsorbBatch trÆ°á»›c, rá»“i cháº¡y cÃ¡c task theo thá»© tá»± FIFO.
    3.  drainDirty(self) (6.1).
    4.  Cháº¡y task vÃ  tick bÃ¬nh thÆ°á»ng.
    5.  endOfTick(self, now): nháº£ cáº¡nh háº¿t háº¡n vÃ  tÃ¡ch (4.5); náº¿u Ä‘Ã£ tÃ¡ch thÃ¬ dá»«ng.
â€¢ Scheduler [CHá»T]: bá» qua region closed ngay khi láº¥y ra khá»i hÃ ng chá» (lá»—i 2); tick má»i region Ä‘ang cÃ³ pendingForward. Region láº» máº·t chÃ¬m gom thÃ nh lÃ´ tá»‘i Ä‘a 64 region [GIáº¢ Äá»ŠNH, Ä‘o sau]; thread Ä‘ang cáº§m lÃ´ lÃ  chá»§ cá»§a má»i region trong lÃ´ Ä‘áº¿n háº¿t lÆ°á»£t, vÃ  má»™t region chá»‰ náº±m trong má»™t lÃ´ táº¡i má»™t thá»i Ä‘iá»ƒm (cá» ticking, CAS). endOfTick chá»‰ Ä‘Æ°á»£c gá»i tá»« vÃ²ng láº·p scheduler, khÃ´ng tá»« trong task (assert Ä‘á»™ sÃ¢u task báº±ng 0).
6.4 Piston vÃ  explosion
â€¢ Piston [CHá»T]: bá»c triggerEvent. Footprint lÃ  má»i chunk giao vá»›i há»™p bao cá»§a cÃ¡c block trong PistonStructureResolver (bá»‹ Ä‘áº©y, bá»‹ phÃ¡, Ã´ Ä‘Ã­ch, Ä‘áº¿, Ä‘áº§u piston), má»Ÿ rá»™ng 2 block má»—i phÃ­a Ä‘á»ƒ gá»“m cáº£ entity Ä‘á»©ng trÃªn hoáº·c cáº¡nh chÃºng [GIáº¢ Äá»ŠNH: 2 block Ä‘á»§ cho entity thÆ°á»ng gáº·p]. Entity bá»‹ Ä‘áº©y náº±m trong footprint khi chunk cá»§a nÃ³ thuá»™c footprint, nÃªn khÃ´ng cÃ²n lá»—i entity ngoÃ i footprint; entity Ä‘ang trong EntityHandoff (6.3) váº¯ng khá»i lÆ°á»£t Ä‘áº©y Ä‘Ã³, lÃ  cÃ¡i giÃ¡ cháº¥p nháº­n Ä‘Æ°á»£c. Footprint khÃ´ng cÃ²n giáº£ Ä‘á»‹nh vÃ nh Ä‘á»‡m liá»n khá»‘i, vÃ¬ region khÃ´ng liá»n khá»‘i.
â€¢ Piston dÃ¹ng atomic: RETRY_LATER thÃ¬ Ä‘áº·t láº¡i blockEvent; Ä‘á»c láº¡i footprint sau khi Ä‘Ã£ cÃ¹ng region, lá»‡ch thÃ¬ thá»­ láº¡i. Piston Ä‘áº©y chÃ©o sang chunk ká» thÃ¬ sinh cáº¡nh NEAR. PistonTransaction.java hiá»‡n dÃ¹ng RegionLocker (hÆ°á»›ng cÅ©), viáº¿t láº¡i theo atomic.
â€¢ Explosion: footprint lÃ  há»™p bao bÃ¡n kÃ­nh ná»• cá»™ng 2 block; REFUSE khi quÃ¡ lá»›n lÃ  cháº¥p nháº­n Ä‘Æ°á»£c.
7. Tráº¡ng thÃ¡i cÃ¡c file Ä‘Ã£ viáº¿t
File
Ná»™i dung
TÃ¬nh tráº¡ng
| File | Ná»™i dung | TÃ¬nh tráº¡ng |
| :--- | :--- | :--- |
| `Region.java`, `RegionState.java`, `EdgeLevel.java`, `LinkKind.java`, `Handoff.java` | Cáº¥u trÃºc lÃµi Region, vÃ²ng Ä‘á»i, má»©c cáº¡nh, task `Handoff` | **[ÄÃƒ LÃ€M & COMPILE OK]** (BÆ°á»›c 1â€“2) |
| `ChunkIndex.java` | Nguá»“n sá»± tháº­t duy nháº¥t `chunkKey -> (Region, ready)` | **[ÄÃƒ LÃ€M & COMPILE OK]** (BÆ°á»›c 1) |
| `RegionEngine.java` | `TABLE`, `send`, `requestLink`, `activate`, `AbsorbBatch`, `drainInbox`, `owns` | **[ÄÃƒ LÃ€M & COMPILE OK]** (BÆ°á»›c 1) |
| `EdgeSet.java`, `RegionGate.java` | Táº­p cáº¡nh `NEAR`/`FAR`, cá»•ng `owns`/`post`/`atomic`/`declareLink`/`removeLink` | **[ÄÃƒ LÃ€M & COMPILE OK]** (BÆ°á»›c 2) |
| `LevelNeighborUpdaterMixin.java`, `PalettedContainerMixin.java` | TÃ¡ch 2 mixin: hook `Level.neighborUpdater` vÃ  táº¯t `ThreadingDetector` | **[ÄÃƒ LÃ€M & COMPILE OK]** (chá» ná»‘i `RegionNeighborUpdater` á»Ÿ BÆ°á»›c 3) |
| `NeighborCommandBuffer.java` | Bá»™ Ä‘á»‡m lá»‡nh (ring buffer máº£ng song song), `DirtySet` | **[ÄÃƒ LÃ€M & COMPILE OK]** (BÆ°á»›c 3b) |
| `RegionNeighborUpdater.java` | Bá»™ Ä‘á»‹nh tuyáº¿n neighbor update qua `RegionGate.post` vá»›i `Handoff`, chá»‘ng hop/cap vÃ o `DirtySet` | **[ÄÃƒ LÃ€M & COMPILE OK]** (BÆ°á»›c 3) |
| `RegionSplit.java` | `endOfTick`, nháº£ cáº¡nh háº¿t háº¡n vÃ  tÃ¡ch | `[THIáº¾U]` |
| `PistonTransaction.java` | Piston theo `atomic` | `[THIáº¾U]` (BÆ°á»›c 5) |

> CÃ¡c file hiá»‡n cÃ³ trong `src/main/java/Thanhhoa/mt_region/` Ä‘Ã£ compile sáº¡ch vá»›i `.\gradlew.bat compileJava` (chÆ°a cÃ³ test Ä‘a luá»“ng).
8. Lá»—i vÃ  thiáº¿u sÃ³t Ä‘Ã£ biáº¿t
Cá»™t tráº¡ng thÃ¡i: Thiáº¿t káº¿ xong nghÄ©a lÃ  má»¥c nÃ y Ä‘Ã£ cÃ³ cÃ¡ch xá»­ lÃ½ trong tÃ i liá»‡u nhÆ°ng chÆ°a hiá»‡n thá»±c vÃ  chÆ°a test.
#
Má»©c
MÃ´ táº£
HÆ°á»›ng sá»­a
Tráº¡ng thÃ¡i
1
Náº·ng
Winner bá»‹ tÃ¡ch lÃºc loser sáº¯p gá»™p vÃ o: chunk cá»§a loser trá» vÃ o region Ä‘Ã£ cháº¿t
gate (4.4.4); loser vÃ  cha cÃ¹ng tryBeginClose
Thiáº¿t káº¿ xong
2
Náº·ng
Scheduler váº«n giá»¯ region cha Ä‘Ã£ tÃ¡ch vÃ  tick nÃ³
Scheduler kiá»ƒm tra closed khi láº¥y ra (6.3)
Thiáº¿t káº¿ xong (phÃ­a engine)
3
Náº·ng
Chá»‰ neighbor update cÃ³ cá»•ng; setBlock, setBlockEntity, addFreshEntity gá»i chÃ©o biÃªn Ä‘i tháº³ng
Cá»•ng ghi owns, post, atomic (6.2); EntityHandoff (6.3)
Thiáº¿t káº¿ xong, chÆ°a code
4
Náº·ng
Task bá»‹ bá» khi vÆ°á»£t hop hoáº·c tráº§n; DIRTY má»›i chá»‰ phÃ¡c á»Ÿ má»©c toÃ n cá»¥c
DIRTY theo tá»«ng region, nhÃ³m theo chunk, DirtyBatch qua biÃªn (6.1)
Thiáº¿t káº¿ xong, chÆ°a code
5
Trung
Ba giao diá»‡n engine khÃ¡c nhau cho cÃ¹ng viá»‡c
Báº£ng chuyá»ƒn Ä‘á»•i á»Ÿ má»¥c 3
Thiáº¿t káº¿ xong, chÆ°a xÃ³a file
6
Trung
route gá»­i Runnable, khÃ´ng cÃ³ chunk()
Bá»c thÃ nh Handoff
Thiáº¿t káº¿ xong
7
Trung
VÃ²ng gá»™p, chuá»—i A, B, C
Gá»™p luÃ´n tá»« id lá»›n sang nhá», gate (4.4.6)
Thiáº¿t káº¿ xong, cáº§n stress test
8
Nháº¹
chunkCount cá»™ng khÃ´ng Ä‘á»“ng bá»™ (sá»‘ liá»‡u cho tráº§n)
AtomicInteger náº¿u cáº§n tráº§n chÃ­nh xÃ¡c
Cháº¥p nháº­n vÆ°á»£t nháº¹ [GIáº¢ Äá»ŠNH]
9
Nháº¹
Entity trong há»™p va cháº¡m piston chÆ°a náº±m trong footprint
Footprint má»Ÿ rá»™ng 2 block vÃ  tÃ­nh theo chunk cá»§a entity (6.4)
Thiáº¿t káº¿ xong
10
Nháº¹
Mod hoáº·c code async cáº§m region cÅ© ngoÃ i engine
KhÃ´ng cháº·n Ä‘Æ°á»£c; chá»‰ tripwire (ACTIVE, CLOSING, DEAD)
Cháº¥p nháº­n
11
Trung
Region khÃ´ng liá»n khá»‘i; má»i chá»— ngáº§m giáº£ Ä‘á»‹nh ká» nhau sai
owns(pos) tra theo chunk; piston vÃ  explosion Ä‘Ã£ bá» giáº£ Ä‘á»‹nh (6.4); cÃ²n rÃ  cÃ¡c chá»— khÃ¡c khi Ä‘á»‘i chiáº¿u source (má»¥c 9)
Thiáº¿t káº¿ xong, cáº§n rÃ  code
12
Trung
Má»™t chunk liÃªn káº¿t nhiá»u region kÃ©o thÃ nh region khá»•ng lá»“
Tráº§n 4096 vÃ  tráº§n FAR 256
Thiáº¿t káº¿ xong
13
Trung
Region láº» máº·t chÃ¬m hÃ ng loáº¡t tá»‘n chi phÃ­ scheduler
Tick theo lÃ´ tá»‘i Ä‘a 64 region (6.3)
Cáº§n Ä‘o [GIáº¢ Äá»ŠNH]
14
Nháº¹
Mod quÃªn removeLink hoáº·c khai bÃ¡o sai
Tripwire log sau 12000 tick idle; khÃ´ng tá»± nháº£
Thiáº¿t káº¿ xong
15
Nháº¹
Mod cÅ© khÃ´ng gá»i declareLink
RÆ¡i vá» post hoáº·c atomic REFUSE; Ä‘Ã£ ghi á»Ÿ má»¥c 1
Cháº¥p nháº­n
16
Trung
Winner Ä‘á»c chunk chÆ°a ready giá»¯a repoint vÃ  Ã¡p batch
owns(pos) tráº£ false khi chÆ°a ready; post vÃ o inbox chÃ­nh mÃ¬nh (4.4.5)
Thiáº¿t káº¿ xong
17
Nháº¹
gate lá»‡ch (Ä‘áº¿m sai, khÃ´ng release khi loser há»§y)
I10, tripwire Ä‘á»‘i chiáº¿u gate vá»›i sá»‘ yÃªu cáº§u chá»
Cáº§n test
18
Trung
setBlock chÃ©o biÃªn tráº£ true khi má»›i post, caller khÃ´ng biáº¿t káº¿t quáº£ tháº­t
NÆ¡i cáº§n káº¿t quáº£ dÃ¹ng atomic; metric CROSS_SETBLOCK (6.2)
Cháº¥p nháº­n [GIáº¢ Äá»ŠNH]
19
Nháº¹
Map block entity Ä‘á»•i sang ConcurrentHashMap cÃ³ thá»ƒ khÃ´ng Ä‘á»•i Ä‘Æ°á»£c kiá»ƒu field
Kiá»ƒm tra khi Ä‘á»‘i chiáº¿u source (má»¥c 9)
[GIáº¢ Äá»ŠNH]
9. Danh sÃ¡ch cáº§n Ä‘á»‘i chiáº¿u vá»›i source
Kiá»ƒm tra tÃªn, chá»¯ kÃ½, descriptor vÃ  hÃ nh vi theo báº£n MC vÃ  mapping Ä‘ang dÃ¹ng:
â€¢ Level: field neighborUpdater (final?), blockEntityTickers vÃ  hÃ ng Ä‘á»£i pending, cá» tickingBlockEntities (tÃªn cÅ© processingLoadedTiles); setBlock(BlockPos, BlockState, int, int); setBlockEntity, removeBlockEntity, addBlockEntityTicker.
â€¢ Tá»« 1.19 má»i neighbor update Ä‘i qua neighborUpdater; chá»¯ kÃ½ cÃ¡c overload cá»§a NeighborUpdater; UPDATE_ORDER; constructor CollectingNeighborUpdater(Level, int); executeUpdate, executeShapeUpdate lÃ  static.
â€¢ PalettedContainer: acquire, release, ThreadingDetector.checkAndLock, kiá»ƒu field data.
â€¢ LevelChunk.setBlockState, LevelChunkSection.setBlockState.
â€¢ PistonBaseBlock.triggerEvent; PistonStructureResolver (resolve, getToPush, getToDestroy); giá»›i háº¡n 12 block.
â€¢ ServerLevel: addFreshEntity, tick, cá» handlingTick.
â€¢ Mixin: MixinExtras @WrapMethod cÃ³ sáºµn; @Redirect trÃªn PUTFIELD khÃ´ng xung Ä‘á»™t vá»›i mod khÃ¡c.
â€¢ Engine: ownership theo region; gá»™p theo yÃªu cáº§u báº±ng requestLink (theo hiá»ƒu biáº¿t cá»§a mÃ¬nh Folia gá»‘c chá»‰ gá»™p theo khoáº£ng cÃ¡ch chunk vÃ  khÃ´ng cÃ³ API gá»™p theo yÃªu cáº§u, cáº§n xÃ¡c nháº­n); ChunkIndex; StateExporter; scheduler bá» qua region closed vÃ  tick region cÃ³ pendingForward.
â€¢ Chunk system: nÆ¡i gá»i unload chunk Ä‘á»ƒ dá»n cáº¡nh (4.5); chunk cÃ³ cá» ready lÆ°u á»Ÿ Ä‘Ã¢u (field má»›i trÃªn LevelChunk hay báº£ng ngoÃ i).
â€¢ Mod FAR tháº­t: kiá»ƒm tra mod ná»‘i xa cá»§a báº¡n thuá»™c kind SAME_REGION hay LATE_OK (má»¥c 12).
10. Káº¿ hoáº¡ch kiá»ƒm chá»©ng
1.  Äá»c source: Ä‘i háº¿t má»¥c 9, sá»­a tÃªn trÆ°á»›c khi compile.
2.  Test báº¥t biáº¿n I1 Ä‘áº¿n I11 (4.7), cÃ³ tripwire: thread khÃ´ng pháº£i chá»§ cháº¡m vÃ o region CLOSING hoáº·c DEAD, hoáº·c ghi vÃ o chunk chÆ°a ready, thÃ¬ log kÃ¨m stack trace.
3.  Stress Ä‘a luá»“ng, cá»‘ tÃ¬nh cháº¡y Ä‘á»“ng thá»i: nhiá»u producer gá»­i vÃ o biÃªn Ä‘ang gá»™p; loser kÃ­ch hoáº¡t gá»™p vÃ o Ä‘Ãºng region sáº¯p tÃ¡ch (kiá»ƒm tra gate); scheduler vá»«a xáº¿p region sáº¯p Ä‘Ã³ng; hai region yÃªu cáº§u gá»™p vÃ o nhau; chuá»—i A, B, C vÃ  chuá»—i dÃ i; nhiá»u loser vÃ o má»™t winner; winner Ä‘ang tick trong lÃºc nháº­n AbsorbBatch (chunk chÆ°a ready bá»‹ ghi); gate bá»‹ lá»‡ch sau khi loser há»§y.
4.  Test hÃ nh vi tá»‘i thiá»ƒu: ba máº¡ch bÄƒng qua biÃªn (dÃ¢y dÃ i ná»‘i Ä‘Ã¨n, repeater clock, chuá»—i observer); báº­t táº¯t cÃ´ng táº¯c thÃ¬ Ä‘Ã¨n cuá»‘i luÃ´n vá» Ä‘Ãºng tráº¡ng thÃ¡i sau vÃ i tick. Piston vÃ  explosion vÆ°á»£t biÃªn (ká»ƒ cáº£ chÃ©o) khÃ´ng gÃ¢y nhÃ¢n Ä‘Ã´i hay máº¥t block. Mod liÃªn káº¿t FAR: declareLink, hoáº¡t Ä‘á»™ng, removeLink, unload má»™t Ä‘áº§u.
5.  Metrics (LongAdder): SAME, MERGE_REQ, DEFERRED, REFUSED, LINKS_NEAR, LINKS_FAR, CAPPED, SPLITS, RESENT, STALE_USE, DROPPED, GATE_RETRY, NOT_READY_POST, routed/local. Cáº£nh bÃ¡o: STALE_USE khÃ¡c 0 á»Ÿ báº£n test; LINKS vÃ  SPLITS cÃ¹ng tÄƒng nhanh nghÄ©a lÃ  thrash; REFUSED cao nghÄ©a lÃ  tráº§n quÃ¡ tháº¥p; RESENT lá»›n hÆ¡n 0 lÃ  bÃ¬nh thÆ°á»ng; GATE_RETRY tÄƒng mÃ£i nghÄ©a lÃ  gate lá»‡ch.
11. Thá»© tá»± hiá»‡n thá»±c
1.  **[ÄÃƒ XONG]** VÃ¡ lá»—i 1 vÃ  2 trong lÃµi: gate (4.4.4), ready, AbsorbBatch (`Region.java`, `ChunkIndex.java`, `RegionEngine.java`). *(Pháº§n scheduler bá» qua region closed ná»‘i khi dá»±ng scheduler).*
2.  **[ÄÃƒ XONG]** Dá»±ng RegionGate vÃ  ChunkIndex; quy vá» má»™t nguá»“n sá»± tháº­t. ThÃªm EdgeSet vÃ  hai má»©c NEAR, FAR; declareLink, removeLink (`EdgeSet.java`, `RegionGate.java`, `LinkKind.java`). ÄÃ£ thÃªm 2 Mixin (`LevelNeighborUpdaterMixin.java`, `PalettedContainerMixin.java`).
3.  **[ÄÃƒ XONG]** Neighbor updater qua `post` vá»›i `Handoff`; `DIRTY` theo region (`RegionNeighborUpdater.java`, `LevelNeighborUpdaterMixin.java`).  
    - **3b. [ÄÃƒ XONG]** `NeighborCommandBuffer.java` + `DirtySet` (chá» ná»‘i vÃ o vÃ²ng tick `drainDirty` cá»§a region).
4.  **[ÄÃƒ XONG]** Cá»•ng cho cÃ¡c Ä‘Æ°á»ng ghi chÃ©o biÃªn (`LevelWriteGuardMixin.java`, `ServerLevelEntityMixin.java`, `RegionGateProvider.java`).
5.  **[ÄÃƒ XONG]** Piston sang `atomic`; rá»“i explosion (`PistonTransactionMixin.java`, `ExplosionGuardMixin.java`).
6.  **[ÄÃƒ XONG]** Tráº¡ng thÃ¡i toÃ n cá»¥c cá»§a `Level` (`LevelGlobalStateManager.java`), `getBlockState` lock-free (`PalettedContainerMixin.java`). *(6b. Máº£ng dÃ y & timing wheel lÃ m sau khi cÃ³ profile).*
7.  Stress test (má»¥c 10.3) cháº¡y song song tá»« bÆ°á»›c 1; khÃ´ng tin giao thá»©c trÆ°á»›c khi test.
12. CÃ¢u há»i má»Ÿ
â€¢ Engine cá»¥ thá»ƒ (fork Folia hay tá»± viáº¿t), báº£n MC, mapping.
â€¢ LiÃªn káº¿t FAR cá»§a mod cáº§n cÃ¹ng region báº¯t buá»™c (SAME_REGION, nhÆ° dÃ¢y ná»‘i trá»±c tiáº¿p) hay chá»‰ cáº§n Ä‘áº¿n nÆ¡i muá»™n vÃ i tick (LATE_OK, nhÆ° teleport)? Loáº¡i sau chá»‰ cáº§n post cÃ³ thá»© tá»±, khÃ´ng cáº§n gá»™p.
â€¢ Chunk Ä‘Ã£ náº±m á»Ÿ region ná»•i khÃ¡c (4.4.7): gá»™p cáº£ hai (máº·c Ä‘á»‹nh hiá»‡n táº¡i) hay rÃºt riÃªng chunk?
â€¢ NgÆ°á»¡ng idle NEAR, cá»­a sá»• chá»‘ng thrash N, tráº§n FAR (256), ngÆ°á»¡ng cáº£nh bÃ¡o FAR idle (12000).
â€¢ Scheduler tick theo lÃ´ cÃ¡c region láº»: kÃ­ch thÆ°á»›c lÃ´, cÃ¡ch chia cho thread.
â€¢ CÃ¡c háº±ng sá»‘ á»Ÿ má»¥c 0 cáº§n Ä‘o trÃªn workload tháº­t.
13. Cáº¥u trÃºc dá»¯ liá»‡u bÃªn trong region [CHá»T]
Bá»• sung cho má»¥c 4 vÃ  6. Quyáº¿t Ä‘á»‹nh: bÃªn trong region chá»‰ cÃ³ má»™t thread ghi, nÃªn dÃ¹ng cáº¥u trÃºc Ä‘Æ¡n luá»“ng tá»‘i Æ°u cho cáº¥p phÃ¡t vÃ  cache, khÃ´ng dÃ¹ng collection concurrent. Cáº¥u trÃºc concurrent chá»‰ cÃ²n á»Ÿ biÃªn region (inbox MPSC, gate). Äá» xuáº¥t bá»c collection concurrent lÃªn tráº¡ng thÃ¡i ná»™i bá»™ region Ä‘Ã£ bá»‹ rÃºt láº¡i.
13.1 Quy táº¯c
â€¢ Dá»¯ liá»‡u nhá», táº¡o nhiá»u (vá»‹ trÃ­, lá»‡nh, sá»± kiá»‡n): Ä‘Ã³ng gÃ³i vÃ o long hoáº·c int, lÆ°u trong máº£ng, khÃ´ng táº¡o object.
â€¢ Táº­p há»£p láº·p má»—i tick (entity tick, ticker, hÃ ng Ä‘á»£i): máº£ng dÃ y hoáº·c ring buffer.
â€¢ Tra cá»©u theo vá»‹ trÃ­: map open-addressing khÃ³a long (fastutil cÃ³ sáºµn trong Minecraft), khÃ´ng boxing.
â€¢ Chá»‰ biÃªn region má»›i dÃ¹ng cáº¥u trÃºc concurrent; ngoáº¡i lá»‡ duy nháº¥t lÃ  map block entity theo chunk, vÃ¬ nÃ³ náº±m trÃªn Ä‘Æ°á»ng Ä‘á»c lock-free (6.2).
â€¢ NhÃ³m dá»¯ liá»‡u theo tá»«ng chunk (ChunkGroup): entity, block entity ticker, scheduled tick, DIRTY, lá»‡nh chá», cáº¡nh. Hai thao tÃ¡c Ä‘á»‘i á»©ng: takeChunks (tÃ¡ch, nháº£) vÃ  putChunks (gá»™p, Ä‘Ã³ng thÃ nh AbsorbBatch); cáº£ hai chá»‰ chuyá»ƒn nguyÃªn khá»‘i nhÃ³m, khÃ´ng duyá»‡t tá»«ng pháº§n tá»­.
â€¢ Field public hoáº·c protected Ä‘ang khai bÃ¡o List hoáº·c Map: cáº¥u trÃºc má»›i pháº£i cÃ i Ä‘Ãºng interface Ä‘Ã³, náº¿u khÃ´ng mod Ä‘á»c field sáº½ gÃ£y [GIáº¢ Äá»ŠNH].
13.2 LÃ m vÃ  bá»
Thá»© tá»± bÃªn dÆ°á»›i theo dá»± Ä‘oÃ¡n, chÆ°a cÃ³ profile xÃ¡c nháº­n.
#
LÃ m
Thay báº±ng
1
BlockPos trong neighbor update
TÃ­nh trÃªn long Ä‘Ã³ng gÃ³i hoáº·c MutableBlockPos dÃ¹ng láº¡i
2
Bá»™ Ä‘á»‡m lá»‡nh vÃ  DIRTY cá»§a chÃ­nh mÃ¬nh
NeighborCommandBuffer (13.3)
3
Entity tick list, block entity ticker
Máº£ng dÃ y, xÃ³a báº±ng hoÃ¡n Ä‘á»•i pháº§n tá»­ cuá»‘i, má»—i pháº§n tá»­ giá»¯ chá»‰ sá»‘ cá»§a nÃ³; bá» hÃ ng pending vÃ  cá» chá»‘ng sá»­a-khi-láº·p
4
Scheduled tick
Timing wheel dáº¡ng máº£ng; chá»‰ lÃ m khi profile cho tháº¥y Ä‘Ã¡ng, cáº§n Ä‘á»c LevelTicks trÆ°á»›c
5
Táº­p cáº¡nh (EdgeSet)
Hai long[] Ä‘áº§u cáº¡nh cá»™ng máº£ng lastActive vÃ  nhÃ£n; chá»‰ má»¥c theo chunk Ä‘á»ƒ nháº£ vÃ  Ä‘á»©t thÃ nh pháº§n liÃªn thÃ´ng nhanh
Bá» (khÃ´ng Ä‘Ã¡ng): players, navigatingMobs, cache SavedData, Level.random, thá»i tiáº¿t, game time, blockEvents, map entity theo UUID hoáº·c id vÃ  map theo chunk (fastutil Ä‘Ã£ gáº§n tá»‘i Æ°u), vÃ  má»i concurrent collection bÃªn trong region.
13.3 NeighborCommandBuffer (Ä‘Ã£ viáº¿t, chÆ°a ná»‘i)
â€¢ Ring buffer dáº¡ng máº£ng song song: long[] vá»‹ trÃ­ Ä‘Ã­ch, long[] vá»‹ trÃ­ nguá»“n, int[] gÃ³i chung. GÃ³i aux: hÆ°á»›ng 3 bit, flags 10 bit, depth 12 bit, hop 4 bit, loáº¡i lá»‡nh 1 bit.
â€¢ KhÃ´ng lÆ°u BlockState hay Block; chá»‰ lÆ°u vá»‹ trÃ­ nguá»“n, lÃºc cháº¡y má»›i Ä‘á»c láº¡i tá»« level.
â€¢ DirtySet: LongOpenHashSet thuá»™c tá»«ng region, cÃ³ drain(budget) Ä‘á»ƒ kÃ­ch láº¡i tá»‘i Ä‘a N vá»‹ trÃ­ má»—i tick vÃ  extract theo chunk khi tÃ¡ch region (takeChunks) hoáº·c nháº­p khi gá»™p (putChunks). ÄÃ¢y lÃ  pháº§n cáº¥u trÃºc dá»¯ liá»‡u cho lá»—i 4 á»Ÿ má»¥c 8.
â€¢ Chá»‰ thread chá»§ Ä‘Æ°á»£c cháº¡m vÃ o. Lá»‡nh tá»« region khÃ¡c Ä‘i qua inbox á»Ÿ biÃªn, chá»§ má»›i push vÃ o khi drain.
â€¢ Giá»›i háº¡n: flags 10 bit, depth 12 bit, hop tá»‘i Ä‘a 15 (ngÆ°á»¡ng hiá»‡n táº¡i lÃ  8); chÆ°a ná»‘i vÃ o RegionNeighborUpdater (váº«n dÃ¹ng Runnable); inbox váº«n lÃ  ConcurrentLinkedQueue vá»›i Handoff lÃ  object nÃªn pháº§n biÃªn chÆ°a tá»‘i Æ°u; chÆ°a compile; cáº§n kiá»ƒm tra tÃªn package fastutil theo phiÃªn báº£n.
13.4 LÆ°u Ã½ khi lÃ m
â€¢ JIT (escape analysis) cÃ³ thá»ƒ Ä‘Ã£ loáº¡i má»™t pháº§n cáº¥p phÃ¡t BlockPos; lá»£i Ã­ch tháº­t thÆ°á»ng náº±m á»Ÿ Ã¡p lá»±c GC vÃ  cache. Äo báº±ng JFR hoáº·c async-profiler (cháº¿ Ä‘á»™ alloc vÃ  CPU) trÃªn server cÃ³ redstone vÃ  entity tháº­t, chá»n 3 chá»— Ä‘á»©ng Ä‘áº§u rá»“i má»›i Ä‘á»•i.
â€¢ Cá» debug: báº­t thÃ¬ má»i ghi vÃ o cÃ¡c cáº¥u trÃºc nÃ y kiá»ƒm tra owns(pos) (ká»ƒ cáº£ cá» ready) vÃ  log stack trace khi sai thread; táº¯t thÃ¬ khÃ´ng tá»‘n gÃ¬. Cáº§n giá»¯ cá» nÃ y cho tripwire (má»¥c 10, báº¥t biáº¿n I4), vÃ¬ khÃ´ng cÃ²n collection concurrent nÃ o che lá»—i.


---

## 14. Nháº­t kÃ½ má»Ÿ rá»™ng, tá»‘i Æ°u & thay Ä‘á»•i ngoÃ i spec gá»‘c (báº£n `1.1-ALPHA`)

CÃ¡c thÃ nh pháº§n Ä‘Ã£ bá»• sung, chá»‰nh sá»­a vÃ  ná»‘i vÃ o Minecraft 1.21.1 (NeoForge `21.1.268`):

1. **VÃ²ng cháº¡y Main-thread & VÃ²ng Ä‘á»i Chunk:**
   - `RegionDriver.java`: cháº¡y tuáº§n tá»± cÃ¡c region cÃ³ viá»‡c trÃªn thread Main cuá»‘i má»—i tick (`ServerTickEvent.Post`), nhiá»u pass (`id` lá»›n trÆ°á»›c `id` nhá»), dÃ¹ng `Iterator.remove()` cho `takeActive()`, `wakeAt` giáº£m táº§n suáº¥t gá»i `RegionSplit.endOfTick` (má»—i `15` tick hoáº·c khi `splitCheck`), tá»± reset `pendingNeighbor` vá» `0` khi `active` rá»—ng, log `stats()` má»—i `1200` tick, vÃ  cháº¡y `RegionDiagnostics.verify` máº·c Ä‘á»‹nh má»—i `200` tick.
   - `RegionEvents.java`: ná»‘i `ServerTickEvent.Post`, `ChunkEvent.Load` (`registerChunk`), `ChunkEvent.Unload` (`requestUnload`), `RegisterCommandsEvent`.
   - `RegionCommands.java`: lá»‡nh `/mtregion stats`, `/mtregion metrics`, `/mtregion verify`.
2. **Gá»™p Ä‘á»“ng bá»™, Bá» cháº·n sau nháº£ & An toÃ n biÃªn:**
   - `RegionEngine.java`: thÃªm `live` (`isLive`/`markLive`), `mergeNow`/`settle` cho phÃ©p `RegionGate.atomic` gá»™p Ä‘á»“ng bá»™ ngay trong láº§n gá»i Ä‘áº§u tiÃªn; `UnloadHandoff` dÃ¹ng `gen` chá»‘ng race load/unload vÃ  bá» qua `dirty.removeIf` khi `dirty` rá»—ng; `Region.RETIRING` sentinel chá»‘ng rÃ² `gate` khi tá»± Ä‘Ã³ng.
   - **Bá» cháº·n sau nháº£ (`isBlocked` -> `0`):** bá» cÆ¡ cháº¿ cháº·n `THRASH_BLOCK_TICKS` sau khi nháº£ cáº¡nh; thay báº±ng kiá»ƒm tra `Region.lastUpdateTick` vÃ  nÃ¢ng `NEAR_IDLE_TICKS` lÃªn `40L` (chá»‰ nháº£ khi chunk/region khÃ´ng cÃ³ báº¥t ká»³ block/neighbor/atomic update nÃ o trong 40 tick).
   - **Háº¡ tráº§n `NEAR`:** Ä‘á»•i `MAX_NEAR_CHUNKS` tá»« `4096` xuá»‘ng `2048`.
   - `ChunkIndex.java`: gÃ³i `(region, ready)` vÃ o object báº¥t biáº¿n `State` Ä‘á»ƒ reader luÃ´n Ä‘á»c nháº¥t quÃ¡n.
   - `BlockEventRetry.java` + `ChunkKeyUtil.Box`: há»— trá»£ `PistonTransactionMixin` má»Ÿ rá»™ng há»™p bao `2` block vÃ  hoÃ£n block event sang tick sau qua `gate.defer(1, ...)`; `ExplosionGuardMixin` hoÃ£n ná»• láº¡i khi `RETRY_LATER`.
3. **Tá»‘i Æ°u cáº¥u trÃºc & Äo lÆ°á»ng:**
   - `EdgeSet.java`: giá»¯ `ArrayList<Edge>` lÃ m nguá»“n sá»± tháº­t, bá»• sung chá»‰ má»¥c phá»¥ `Long2ObjectOpenHashMap<ObjectArrayList<Edge>> adj` giÃºp `touchIfPresent`, `addOrTouch`, `removeAllTouching` thoÃ¡t nhanh; vÃ¡ `Edge.matches(...)` dÃ¹ng `Objects.equals(this.owner, own)`.
   - `RegionMetrics.java`: Ä‘áº§y Ä‘á»§ bá»™ Ä‘áº¿m `LongAdder` theo Má»¥c 10.5 (`snapshot()`).
   - `RegionDiagnostics.java`: kiá»ƒm tra tá»± Ä‘á»™ng cÃ¡c báº¥t biáº¿n `I1`, `I3`, `I6`â€“`I8`, `I10`, `I11`.
4. **Háº¡ táº§ng chuáº©n bá»‹ cho Multi-thread / Halo 1-tick (Ä‘Ã£ Ä‘áº·t sáºµn, `MULTI_THREAD_ENABLED = false` nÃªn chá»‰ cháº¡y Main-thread):**
   - `ChunkIndex.ChunkEntry.chunk`: giá»¯ `volatile LevelChunk` trá»±c tiáº¿p trong `ChunkEntry` (1 nguá»“n sá»± tháº­t duy nháº¥t, dá»n cÃ¹ng `UnloadHandoff`).
   - `RegionEngine.acting` chuyá»ƒn sang `ThreadLocal<Region>` Ä‘á»“ng bá»™ vá»›i `WORKER_REGION`, há»— trá»£ cáº£ Main-thread láº«n worker thread; `mergeNow` tá»± táº¯t khi `MULTI_THREAD_ENABLED = true`.
   - `StampedHandoff` trong `RegionEngine`: gáº¯n tem `(tick, srcRegionId, seq)` khi `send` vÃ  sort táº¥t Ä‘á»‹nh trong `drainInbox`.
   - `GhostOverlay.java`: lÆ°u `pos -> oldBlockState` (tick `N-1`) trÃªn tá»«ng `Region` (`recordGhost`/`readGhost`) vÃ  `clear()` cuá»‘i tick trong `RegionDriver`.
   - `ServerChunkCacheMixin.java`: hook `getChunkNow`, `getChunk(FULL)`, `hasChunk` chá»‰ kÃ­ch hoáº¡t khi `isRegionWorker() == true` vÃ  khÃ´ng fallback vá» vanilla blocking.
   - `RegionScheduler.java`: worker pool 2 pha ná»‘i vÃ o `RegionDriver` (chá»‰ cháº¡y khi `MULTI_THREAD_ENABLED = true`).
5. **TÃ¡i cáº¥u trÃºc & Dá»n dáº¹p:**
   - TÃ¡ch `core` thÃ nh `core/region`, `core/link`, `core/gate`, `neighbor`, `manager`, `util`, `event`, `command`, `mixin`; thÃªm `RegionManager` vÃ  `LevelGlobalStateManager`; nÃ¢ng `mod_version` lÃªn `1.1-ALPHA`; xÃ³a `Config.java` vÃ  code máº«u NeoForge.
   - LÆ°u má»‘c patch á»•n Ä‘á»‹nh táº¡i `mt_region_1.1-alpha_mainthread.patch` vÃ  `mt_region_1.1-alpha_halo_ready.patch`.
6. **Xá»­ lÃ½ vÆ°á»£t tráº§n `cap`, tÃ¡ch Ä‘Ã´i region (`splitIntoTwoRegions`) & liÃªn káº¿t chÃ©o biÃªn (`crossLinked`):**
   - `Region.java`: bá»• sung cá» `volatile boolean crossLinked` vÃ  táº­p `bridgeChunks` Ä‘á»ƒ Ä‘Ã¡nh dáº¥u cÃ¡c chunk biÃªn liÃªn káº¿t chÃ©o.
   - `RegionEngine.java`: bá»• sung `LinkResult.BRIDGE_LINKED`. Khi `requestLink` gáº·p `L.committed + W.committed > cap`, thay vÃ¬ tá»« chá»‘i cá»©ng (`REFUSED_CAP`), giá»¯ nguyÃªn 2 region riÃªng, báº­t `crossLinked = true` trÃªn cáº£ hai vÃ  ghi nháº­n cáº·p chunk biÃªn vÃ o `bridgeChunks`, tráº£ `BRIDGE_LINKED`.
   - `RegionSplit.java`: thÃªm cháº¿ Ä‘á»™ `splitIntoTwoRegions(Region r, long now)` rÃ£ 1 region thÃ nh 2 region con (`50/50`), phÃ¢n phá»‘i cáº¡nh ná»™i bá»™ + `dirty`, báº­t `crossLinked = true` vÃ  Ä‘Ã¡nh dáº¥u `bridgeChunks` á»Ÿ biÃªn; Ä‘á»“ng thá»i tá»± Ä‘á»™ng xÃ³a `crossLinked` vÃ  `bridgeChunks` trong `endOfTick` khi region idle hoÃ n toÃ n.
   - `RegionGate.java`: `declareLink` map `BRIDGE_LINKED -> DeclareStatus.OK_SOFT`; `atomic` tráº£ `AtomicStatus.REFUSE` khi gáº·p `BRIDGE_LINKED` Ä‘á»ƒ khÃ´ng gá»™p vÆ°á»£t tráº§n; má»i giao tiáº¿p biÃªn giá»¯a 2 region khÃ¡c nhau (bao gá»“m `crossLinked`) Ä‘i qua `mustPost` -> `inbox` (cháº¥p nháº­n trá»… 1 tick).
7. **Dá»n trÃ¹ng láº·p class & Ä‘áº£m báº£o luá»“ng dirty khÃ´ng máº¥t:**
   - XÃ³a `NeighborCommandBuffer.java` (ring buffer + `dirtySet` riÃªng khÃ´ng cÃ³ chá»— drain); ná»‘i tháº³ng nhÃ¡nh quÃ¡ `MAX_HOPS`/`MAX_PENDING` trong `RegionNeighborUpdater` vÃ o `gate.markDirty(target.asLong())` (Ä‘Æ°á»ng cháº¡y tháº­t cá»§a `Region.dirty` + `RegionDriver.drainDirty`).
   - `RegionNeighborUpdater` dÃ¹ng chung `gate.engine().pendingNeighbor` thay cho `AtomicInteger pendingCount` tÃ¡ch rá»i â€” Ä‘áº£m báº£o cÆ¡ cháº¿ tá»± chá»¯a `pendingNeighbor.set(0)` trong `RegionDriver` vÃ  `stats()` hoáº¡t Ä‘á»™ng thá»±c táº¿.
   - `RegionScheduler.java` bá» báº£n sao inline `drainInbox+drainDirty`; chá»‰ nháº­n `Consumer<Region> worker` vÃ  gá»i `worker.accept(r)` â†’ logic thá»±c thi Ä‘áº·t táº­p trung 1 chá»— á»Ÿ `RegionDriver.runRegionWork(Region r)`.
8. **ShadowRelayEngine (engine táº¡m kiá»ƒm thá»­ Ä‘Æ°á»ng á»‘ng multi-thread):**
   - `ShadowRelayEngine.java`: cáº¥p Ä‘áº§y Ä‘á»§ `ExecutorService` (`MT-ShadowWorker-*`), `ReentrantLock` theo `region.id` chá»‘ng xung Ä‘á»™t ghi chÃ©o, `ThreadLocal<Region>` (`WORKER_REGION`). Worker nháº­n batch region, rÃºt `inbox`/`dirty`, sáº¯p xáº¿p theo `(sortKey, seq)`, Ä‘áº©y vá» `mainRelayQueue` (`ConcurrentLinkedQueue<RelayedTask>`) â€” **khÃ´ng thá»±c thi logic game trÃªn worker**. Sau barrier, `drainOnMain()` thá»±c thi toÃ n bá»™ trÃªn Main thread.
   - Báº­t qua JVM flag: `.\gradlew.bat runClient "-Dmt_region.shadowRelay=true"` (khÃ´ng cáº§n sá»­a code).
   - `MULTI_THREAD_ENABLED` vÃ  `ShadowRelayEngine.ENABLED` Ä‘á»u Ä‘á»c tá»« `Boolean.getBoolean(...)` â†’ cÃ³ thá»ƒ báº­t/táº¯t báº±ng flag `-D` mÃ  khÃ´ng cáº§n build láº¡i.
   - Kiá»ƒm thá»­: `runShadowTest` xÃ¡c nháº­n 100% handoff + dirty cháº¡y trÃªn Main, 0 vi pháº¡m báº¥t biáº¿n.
9. **Test suite tự động (không cần Minecraft runtime):**
   - Dời toàn bộ test ra package `Thanhhoa.mt_region.test` (ngoài `core`), chạy qua `.\gradlew.bat runRegionTests runRegionBench runShadowTest`.
   - `RegionCrossLinkTest`: 4 ca kiểm thử × 2 chế độ (MAIN_THREAD / MULTI_THREAD) — cap → BRIDGE_LINKED, splitIntoTwoRegions, idle cleanup, release → no BLOCKED.
   - `RegionStabilityAndBenchTest`: soak 500 tick (256 chunk, trộn link/post/atomic/split/unload), verify bất biến 11 lần; + 6 benchmark latency/throughput chi tiết (p50/p95/p99/max).
   - `ShadowRelayEngineTest`: kiểm chứng worker-to-main relay pipeline.
10. **Entity tick & BlockEntity tick phân vùng theo region (Mục 15.1 & 15.2):**
   - `EntityTickRegionMixin`: `@Inject` vào `ServerLevel.tickNonPassenger(Entity)` (không dùng `tickEntity` vì không tồn tại trong NeoForge 1.21.1). Khi `acting != null` và chunk không thuộc region đang chạy: gọi `gate.transferEntity(...)` để gỡ ownership khỏi region cũ, chuyển sang inbox chủ chunk mới và tick với `ThreadLocal<Boolean> RELAYING` chống đệ quy.
   - `BlockEntityTickRegionMixin`: `@Redirect` vào `TickingBlockEntity.tick()` bên trong `tickBlockEntities`. Capture được `ticker` trực tiếp từ redirect — không cần `LocalCapture`. Khi `acting != null` và chunk không thuộc region đang chạy: defer tick sang inbox chủ chunk.
   - Cả hai đã đăng ký trong `mt_region.mixins.json`.
11. **Read-with-reply Handoff, Entity Transfer, Diagnostics I12/I13 & Stats (Mục 15.3 & 15.4):**
   - `ReadWithReply.java` + `RegionGate.requestRead(...)`: pattern đọc xuyên biên 2 tick (request → targetChunk → replyChunk → `onReply`), kèm helper `ReadWithReply.requestBlockEntity(...)`.
   - `Region.entityChunks` (`Int2LongOpenHashMap` ánh xạ `entityId -> chunkKey`): đồng bộ xuyên suốt `AbsorbBatchHandoff` (merge), `RegionSplit.split` / `splitIntoTwoRegions`, và `UnloadHandoff`; `RegionGate.transferEntity(...)` chuyển quyền sở hữu entity qua biên.
   - `RegionDiagnostics.verify`: bổ sung bất biến **I12** (`entityChunks` chỉ trỏ vào chunk thuộc region) và **I13** (`bridgeChunks` chỉ tồn tại khi `crossLinked` và các chunk biên phải còn trong `chunkIndex`).
   - `RegionDriver.stats()` (hiển thị qua `/mtregion stats`): bổ sung `crossLinked` và `entities`.
   - `ReadWithReplyAndEntityTest` (chạy qua `.\gradlew.bat runFeatureTests`): kiểm chứng roundtrip 2 tick Main/MT + transfer/merge/split/unload với 0 vi phạm bất biến.

---

## 15. Lộ trình & Trạng thái mở rộng

> [!IMPORTANT]
> Mục này ghi nhận trạng thái các tính năng mở rộng (tính đến bản `1.1-ALPHA`).
> Các hạng mục P0, P1 và kiểm tra bất biến/stats (P2–P3) đã được triển khai và kiểm thử qua `runRegionTests`, `runRegionBench`, `runShadowTest`, `runFeatureTests`.

### 15.1 Entity tick trực thuộc region ✅ Đã triển khai

| Hạng mục | Hiện trạng |
|---|---|
| **Phân vùng entity tick theo region** | ✅ `EntityTickRegionMixin` — `@Inject` vào `ServerLevel.tickNonPassenger`, defer entity sang inbox chủ chunk khi `acting != null` và chunk không thuộc region; Main-thread (`acting == null`) bỏ qua guard |
| **Guard spawn chéo biên** | ✅ Có — `ServerLevelEntityMixin` guard `addFreshEntity` → đẩy về inbox chủ chunk |
| **Guard entity tick chéo biên** | ✅ `EntityTickRegionMixin` kiểm tra `gate.owns(chunkKey)` trước mỗi tick entity |
| **Chống đệ quy khi relay** | ✅ `ThreadLocal<Boolean> RELAYING` — bỏ qua inject khi Handoff gọi lại `tickNonPassenger` |
| **Entity chuyển chunk / region** | ✅ `Region.entityChunks` + `RegionGate.transferEntity(...)` — chuyển ownership + đồng bộ qua merge, split, unload |

### 15.2 BlockEntity tick trực thuộc region ✅ Đã triển khai

| Hạng mục | Hiện trạng |
|---|---|
| **Phân vùng BE tick theo region** | ✅ `BlockEntityTickRegionMixin` — `@Redirect` vào `TickingBlockEntity.tick()` trong `ServerLevel.tickBlockEntities()` |
| **Guard set/remove/addTicker chéo biên** | ✅ Có — `LevelWriteGuardMixin` guard `setBlockEntity`, `removeBlockEntity`, `addBlockEntityTicker` |
| **BE tick chéo biên** | ✅ `@Redirect` capture `TickingBlockEntity` trực tiếp, defer sang inbox chủ chunk khi `acting != null` và chunk không thuộc region |
| **Đọc dữ liệu BE từ region khác** | ✅ `ReadWithReply.requestBlockEntity(...)` / `RegionGate.requestRead(...)` |

### 15.3 Đọc dữ liệu BlockEntity xuyên biên region ✅ Đã triển khai

Đã cài đặt pattern **read-with-reply** (trễ 2 tick) qua `ReadWithReply.java` và `RegionGate.requestRead(...)`:
```
Region A (replyChunk) cần đọc BE tại pos P (targetChunk thuộc Region B):
  1. A gọi gate.requestRead(...) / ReadWithReply.requestBlockEntity(...) -> gửi ReadHandoff vào inbox B.
  2. Tick B: đọc dữ liệu / BlockEntity snapshot, gửi ReplyHandoff về replyChunk (inbox A).
  3. Tick A (+1): áp dụng kết quả qua callback onReply.
```

### 15.4 Bảng tổng hợp tính năng mở rộng

| Tính năng | Mức độ ưu tiên | Trạng thái / Ghi chú |
|---|---|---|
| Entity tick phân vùng | P0 | ✅ `EntityTickRegionMixin` |
| BlockEntity tick phân vùng | P0 | ✅ `BlockEntityTickRegionMixin` |
| Read-with-reply Handoff | P1 | ✅ `ReadWithReply` + `RegionGate.requestRead` |
| Entity transfer Handoff | P1 | ✅ `Region.entityChunks` + `RegionGate.transferEntity` |
| `RegionDiagnostics` I12/I13 | P2 | ✅ I12 (entityChunks thuộc region) & I13 (bridgeChunks hợp lệ) |
| `RegionCommands` stats mở rộng | P3 | ✅ `/mtregion stats` hiển thị thêm `crossLinked` và `entities` |
| Persistence region state qua save/load | P2 (Ngoài phạm vi Mục 1) | ❌ Chưa làm — theo Mục 1 "Save chunk: ngoài phạm vi"; restart server sẽ re-link chunk từ đầu |
