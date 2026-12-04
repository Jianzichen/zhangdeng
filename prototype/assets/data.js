/* 原型示例数据（评分为近似值，仅用于视觉稿） */
window.FILMS = [
  { id: "mood", title: "花样年华", en: "In the Mood for Love", year: 2000, kind: "电影", region: "中国香港",
    director: "王家卫", runtime: 98, genres: ["剧情", "爱情"], douban: 8.8, imdb: 8.1, tmdb: 8.1, votes: "48.6 万",
    dist: [72, 22, 5, 1, 0],
    cast: ["梁朝伟", "张曼玉", "潘迪华", "萧炳林", "张耀扬"],
    line: "两个人在狭窄楼道里错身而过的那几秒，比任何一句台词都长。",
    synopsis: "1962 年的香港，报馆编辑周慕云与邻居苏丽珍同日搬进一栋公寓。两人渐渐发现，各自的伴侣早已走到了一起。他们一起揣摩对方伴侣如何开始，却在排练里一点点认真起来。",
    sources: ["量子资源", "非凡资源", "索尼资源"] },
  { id: "chungking", title: "重庆森林", en: "Chungking Express", year: 1994, kind: "电影", region: "中国香港",
    director: "王家卫", runtime: 102, genres: ["剧情", "爱情"], douban: 8.8, imdb: 8.0, tmdb: 7.9, votes: "62.1 万",
    dist: [68, 25, 6, 1, 0], cast: ["林青霞", "金城武", "梁朝伟", "王菲"],
    line: "每个罐头都有保质期，这座城市里的人在找一样不会过期的东西。",
    synopsis: "两段发生在九龙夜里的故事：失恋的警察 223 在重庆大厦遇见戴金色假发的女人；巡警 663 每晚到快餐店买厨师沙拉，店员阿菲悄悄走进了他的公寓。",
    sources: ["量子资源", "非凡资源"] },
  { id: "farewell", title: "霸王别姬", en: "Farewell My Concubine", year: 1993, kind: "电影", region: "中国大陆",
    director: "陈凯歌", runtime: 171, genres: ["剧情", "同性"], douban: 9.6, imdb: 8.1, tmdb: 8.2, votes: "235 万",
    dist: [87, 11, 2, 0, 0], cast: ["张国荣", "张丰毅", "巩俐", "葛优"],
    line: "说好的一辈子，差一年、一个月、一天、一个时辰，都不算一辈子。",
    synopsis: "程蝶衣与段小楼自幼在戏班学戏，一个唱虞姬，一个唱霸王。半个世纪里，戏台上的生死与戏台下的时代缠在一起。",
    sources: ["量子资源", "非凡资源", "暴风资源", "索尼资源"] },
  { id: "yiyi", title: "一一", en: "Yi Yi", year: 2000, kind: "电影", region: "中国台湾",
    director: "杨德昌", runtime: 173, genres: ["剧情", "家庭"], douban: 9.1, imdb: 8.1, tmdb: 7.9, votes: "38.2 万",
    dist: [78, 18, 3, 1, 0], cast: ["吴念真", "李凯莉", "金燕玲", "张洋洋"],
    line: "小洋洋拍下大人的后脑勺：你看不到的，我拍给你看。",
    synopsis: "一场婚礼、一次中风、一段旧情，台北一户中产人家在一年里各自碰到了人生的问题。八岁的洋洋拿着相机，想看见别人看不见的那一半。",
    sources: ["非凡资源"] },
  { id: "bullets", title: "让子弹飞", en: "Let the Bullets Fly", year: 2010, kind: "电影", region: "中国大陆",
    director: "姜文", runtime: 132, genres: ["剧情", "喜剧", "动作"], douban: 9.0, imdb: 7.3, tmdb: 7.1, votes: "136 万",
    dist: [70, 23, 6, 1, 0], cast: ["姜文", "葛优", "周润发", "刘嘉玲"],
    line: "让子弹飞一会儿。",
    synopsis: "北洋年间，土匪张麻子劫了买官上任的马邦德，冒名去鹅城当县长，和当地恶霸黄四郎斗智斗勇。",
    sources: ["量子资源", "暴风资源"] },
  { id: "dune", title: "沙丘：第二部", en: "Dune: Part Two", year: 2024, kind: "电影", region: "美国",
    director: "丹尼斯·维伦纽瓦", runtime: 166, genres: ["科幻", "冒险"], douban: 8.3, imdb: 8.5, tmdb: 8.2, votes: "41.7 万",
    dist: [46, 38, 13, 2, 1], cast: ["提莫西·查拉梅", "赞达亚", "丽贝卡·弗格森", "哈维尔·巴登"],
    line: "沙丘上每一个脚印，都会被风抹平，除了预言。",
    synopsis: "保罗·厄崔迪与弗雷曼人并肩，为家族复仇，同时要在爱人与宇宙命运之间做出选择。",
    sources: ["量子资源", "非凡资源", "索尼资源"] },
  { id: "br2049", title: "银翼杀手 2049", en: "Blade Runner 2049", year: 2017, kind: "电影", region: "美国",
    director: "丹尼斯·维伦纽瓦", runtime: 164, genres: ["科幻", "悬疑"], douban: 8.4, imdb: 8.0, tmdb: 7.6, votes: "39.4 万",
    dist: [50, 34, 13, 2, 1], cast: ["瑞恩·高斯林", "哈里森·福特", "安娜·德·阿玛斯"],
    line: "橘色的雾里，一个复制人在找自己是不是被生下来的证据。",
    synopsis: "银翼杀手 K 发现了一个埋藏多年的秘密，它可能让剩下的社会陷入混乱，也指向失踪三十年的前任银翼杀手戴克。",
    sources: ["非凡资源", "暴风资源"] },
  { id: "parasite", title: "寄生虫", en: "Parasite", year: 2019, kind: "电影", region: "韩国",
    director: "奉俊昊", runtime: 132, genres: ["剧情", "喜剧"], douban: 8.8, imdb: 8.5, tmdb: 8.5, votes: "178 万",
    dist: [60, 32, 7, 1, 0], cast: ["宋康昊", "李善均", "赵汝贞", "崔宇植"],
    line: "雨水从山上的豪宅一路流到半地下室，气味却留了下来。",
    synopsis: "住在半地下室的金家四口，一个接一个用假身份进入富豪朴社长家工作，一场暴雨之后，一切失去了控制。",
    sources: ["量子资源", "非凡资源", "暴风资源"] },
  { id: "sister", title: "海街日记", en: "Our Little Sister", year: 2015, kind: "电影", region: "日本",
    director: "是枝裕和", runtime: 128, genres: ["剧情", "家庭"], douban: 8.8, imdb: 7.4, tmdb: 7.5, votes: "54.0 万",
    dist: [62, 31, 6, 1, 0], cast: ["绫濑遥", "长泽雅美", "夏帆", "广濑铃"],
    line: "镰仓的老房子里，梅子酒一年一年地酿，姐妹一个一个地长大。",
    synopsis: "三姐妹在父亲的葬礼上见到了同父异母的妹妹铃，邀请她一起回镰仓的老宅生活。",
    sources: ["非凡资源", "索尼资源"] },
  { id: "sunrise", title: "爱在黎明破晓前", en: "Before Sunrise", year: 1995, kind: "电影", region: "美国",
    director: "理查德·林克莱特", runtime: 101, genres: ["剧情", "爱情"], douban: 8.8, imdb: 8.1, tmdb: 7.9, votes: "83.3 万",
    dist: [64, 28, 7, 1, 0], cast: ["伊桑·霍克", "朱莉·德尔佩"],
    line: "在维也纳下车，只有一个晚上，天亮就分开。",
    synopsis: "美国青年杰西在火车上遇见法国女孩赛琳，他说服她一起在维也纳下车，用一个晚上走遍这座城市。",
    sources: ["量子资源"] },
  { id: "blossoms", title: "繁花", en: "Blossoms Shanghai", year: 2023, kind: "剧集", region: "中国大陆",
    director: "王家卫", runtime: 45, episodes: 30, genres: ["剧情", "年代"], douban: 8.7, imdb: 7.6, tmdb: 7.8, votes: "49.5 万",
    dist: [58, 30, 9, 2, 1], cast: ["胡歌", "马伊琍", "唐嫣", "辛芷蕾", "游本昌"],
    line: "九十年代的黄河路，霓虹一亮，阿宝就是宝总。",
    synopsis: "1990 年代初的上海，青年阿宝在黄河路、进贤路和外贸公司之间闯荡，从一无所有到风生水起，也一次次重新认识自己。",
    sources: ["量子资源", "非凡资源", "暴风资源"] },
  { id: "perfect", title: "完美的日子", en: "Perfect Days", year: 2023, kind: "电影", region: "日本",
    director: "维姆·文德斯", runtime: 124, genres: ["剧情"], douban: 8.4, imdb: 7.9, tmdb: 7.8, votes: "22.3 万",
    dist: [48, 37, 12, 2, 1], cast: ["役所广司", "柄本时生", "中野有纱"],
    line: "清扫完公共厕所，他抬头拍下树叶间的光。",
    synopsis: "东京的公厕清洁工平山，每天重复着简单的生活：听磁带、读书、拍树影。几次意外的相遇，让他平静的日子起了涟漪。",
    sources: ["非凡资源"] },
  { id: "anatomy", title: "坠落的审判", en: "Anatomy of a Fall", year: 2023, kind: "电影", region: "法国",
    director: "茹斯汀·特里耶", runtime: 152, genres: ["剧情", "悬疑"], douban: 8.5, imdb: 7.7, tmdb: 7.7, votes: "26.1 万",
    dist: [52, 36, 10, 1, 1], cast: ["桑德拉·惠勒", "斯万·阿劳德", "米罗·马沙多·格拉纳"],
    line: "雪地上一具尸体，一个失明的孩子是唯一的证人。",
    synopsis: "作家桑德拉的丈夫从阿尔卑斯山小屋坠亡，她成了头号嫌疑人。一年后的庭审，把一段婚姻拆开给所有人看。",
    sources: ["量子资源", "索尼资源"] },
  { id: "season", title: "漫长的季节", en: "The Long Season", year: 2023, kind: "剧集", region: "中国大陆",
    director: "辛爽", runtime: 50, episodes: 12, genres: ["剧情", "悬疑"], douban: 9.4, imdb: 8.4, tmdb: 8.3, votes: "68.9 万",
    dist: [82, 14, 3, 1, 0], cast: ["范伟", "秦昊", "陈明昊", "李庚希"],
    line: "往前看，别回头。",
    synopsis: "东北小城桦林，出租车司机王响一次接单，遇到了一桩与十八年前碎尸案相关的线索，三个老伙计重新聚到一起。",
    sources: ["量子资源", "非凡资源"] },
  { id: "burning", title: "燃烧", en: "Burning", year: 2018, kind: "电影", region: "韩国",
    director: "李沧东", runtime: 148, genres: ["剧情", "悬疑"], douban: 7.9, imdb: 7.5, tmdb: 7.4, votes: "30.6 万",
    dist: [32, 41, 21, 4, 2], cast: ["刘亚仁", "史蒂文·元", "全钟瑞"],
    line: "他说他每隔两个月烧掉一座塑料棚，没人会在意。",
    synopsis: "送货员钟秀偶遇儿时邻居惠美，惠美从非洲旅行回来时带回了神秘的男人本。之后，惠美消失了。",
    sources: ["非凡资源"] },
  { id: "pastlives", title: "过往人生", en: "Past Lives", year: 2023, kind: "电影", region: "美国",
    director: "席琳·宋", runtime: 106, genres: ["剧情", "爱情"], douban: 7.6, imdb: 7.8, tmdb: 7.8, votes: "18.7 万",
    dist: [28, 42, 24, 5, 1], cast: ["格蕾塔·李", "刘台午", "约翰·马加罗"],
    line: "二十四年后，他们在纽约重逢，只有一个星期。",
    synopsis: "娜英和海成是首尔的青梅竹马，十二岁那年娜英随家人移民。二十多年后，海成飞到纽约见她。",
    sources: ["量子资源"] },
  { id: "shoplifters", title: "小偷家族", en: "Shoplifters", year: 2018, kind: "电影", region: "日本",
    director: "是枝裕和", runtime: 121, genres: ["剧情", "家庭"], douban: 8.7, imdb: 7.9, tmdb: 7.9, votes: "71.4 万",
    dist: [57, 34, 8, 1, 0], cast: ["中川雅也", "安藤樱", "松冈茉优", "树木希林"],
    line: "没有血缘的一家人，挤在东京一间旧平房里。",
    synopsis: "治和儿子祥太靠顺手牵羊补贴家用，寒夜里，他们把一个被虐待的小女孩带回了家。",
    sources: ["非凡资源", "暴风资源"] }
];
window.FILM = Object.fromEntries(window.FILMS.map(f => [f.id, f]));

window.CONTINUE = [
  { id: "blossoms", ep: 7, left: "剩 23 分钟", pct: 48 },
  { id: "season", ep: 4, left: "剩 31 分钟", pct: 38 },
  { id: "dune", left: "剩 1 小时 12 分", pct: 57 },
  { id: "anatomy", left: "剩 40 分钟", pct: 74 }
];

window.COLLECTIONS = [
  { title: "九十年代的香港夜晚", note: "霓虹、雨水和走廊，王家卫把一座城市拍成了心事。", ids: ["chungking", "mood", "farewell", "blossoms"] },
  { title: "镜头对准餐桌的导演", note: "是枝裕和、杨德昌，用一顿饭讲完一家人。", ids: ["sister", "shoplifters", "yiyi", "perfect"] }
];
window.NEW_ARRIVALS = ["anatomy", "pastlives", "perfect", "dune", "season", "burning"];
window.HIDDEN_GEMS = ["yiyi", "burning", "sunrise", "sister", "perfect"];

window.CHANNEL_GROUPS = ["央视", "卫视", "港澳台", "电影轮播"];
window.CHANNELS = [
  { no: 1, name: "CCTV-1 综合", group: "央视", now: "新闻联播", next: "焦点访谈 19:38", pct: 62, img: "farewell" },
  { no: 6, name: "CCTV-6 电影", group: "央视", now: "电影：让子弹飞", next: "电影：海街日记 21:40", pct: 35, img: "bullets" },
  { no: 9, name: "CCTV-9 纪录", group: "央视", now: "航拍中国 第四季", next: "自然传奇 20:30", pct: 70, img: "dune" },
  { no: 13, name: "CCTV-13 新闻", group: "央视", now: "新闻直播间", next: "东方时空 20:00", pct: 20, img: "season" },
  { no: 21, name: "湖南卫视", group: "卫视", now: "歌手 2026", next: "快乐大本营 22:00", pct: 15, img: "blossoms" },
  { no: 22, name: "东方卫视", group: "卫视", now: "繁花 第 12 集", next: "极限挑战 21:30", pct: 52, img: "blossoms" },
  { no: 23, name: "浙江卫视", group: "卫视", now: "奔跑吧", next: "王牌对王牌 21:20", pct: 44, img: "sunrise" },
  { no: 31, name: "凤凰中文", group: "港澳台", now: "锵锵行天下", next: "凤凰大视野 20:00", pct: 66, img: "chungking" },
  { no: 32, name: "翡翠台", group: "港澳台", now: "东张西望", next: "爱回家 20:30", pct: 30, img: "mood" },
  { no: 41, name: "经典港片轮播", group: "电影轮播", now: "重庆森林", next: "花样年华 21:15", pct: 81, img: "chungking" },
  { no: 42, name: "科幻电影轮播", group: "电影轮播", now: "银翼杀手 2049", next: "沙丘：第二部 22:10", pct: 24, img: "br2049" }
];

window.DIARY = [
  { d: 28, m: "11月", id: "perfect", stars: 4.5, note: "树影那段，想起小时候午睡。" },
  { d: 24, m: "11月", id: "parasite", stars: 4 },
  { d: 19, m: "11月", id: "sunrise", stars: 5, note: "第三次看，还是在唱片店那场戏屏住呼吸。" },
  { d: 12, m: "11月", id: "burning", stars: 3.5 },
  { d: 30, m: "10月", id: "yiyi", stars: 5 }
];

window.SOURCE_CONFIGS = [
  { name: "我的主配置", url: "https://example.com/tvbox/main.json", sites: 46, lives: 3, active: true },
  { name: "备用线路", url: "https://example.org/box.json", sites: 28, lives: 1 }
];
window.SITES = [
  { name: "量子资源", type: "JSON", ms: 182 }, { name: "非凡资源", type: "JSON", ms: 246 },
  { name: "暴风资源", type: "XML", ms: 410 }, { name: "索尼资源", type: "Spider", ms: 655 },
  { name: "红牛资源", type: "Spider", ms: null }
];

window.IMG = function (id, kind) {
  const m = (window.IMAGES || {})[id] || {};
  const f = kind === "poster" ? (m.poster || m.backdrop) : (m.backdrop || m.poster);
  return f ? "assets/img/" + f : "";
};
window.STARS = function (n) {
  return `<span class="stars" style="--p:${(n / 5) * 100}%" aria-label="${n} 星">★★★★★</span>`;
};
window.esc = s => String(s).replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
