import type { Chat, Message, Snapshot, User } from './types';
const ago = (minutes:number) => new Date(Date.now() - minutes * 60000).toISOString();
export const demoUser:User = {id:1,name:'آرمان رضایی',username:'arman',bio:'به وقت زندگی 🌿',role_id:1,allow_invites:true};
const users:User[] = [
  {id:2,name:'نگار محمدی',username:'negar',online:true,bio:'طراح تجربه‌های ساده، عاشق روزهای بارانی 🌱'},
  {id:3,name:'علی احمدی',username:'ali',online:true},
  {id:4,name:'سارا کریمی',username:'sara'},
  {id:5,name:'امیر حسینی',username:'amir'},
  {id:6,name:'رها نادری',username:'raha',online:true},
];
function msg(id:number,conversation_id:number,sender_id:number,body:string,minutes:number,extra:Partial<Message>={}):Message {
  return {id,conversation_id,sender_id,body,kind:'text',client_id:`demo-${id}`,created_at:ago(minutes),sender: sender_id===1?demoUser:users.find(u=>u.id===sender_id),seen_count:sender_id===1?1:0,media:[],...extra};
}
export function initialDemo():Snapshot {
  const messages:Record<number,Message[]> = {
    11:[
      msg(101,11,2,'سلام آرمان! صبح بخیر ☀️',120),
      msg(102,11,2,'بالاخره برای آخر هفته برنامه ریختم. یه کلبه‌ی کوچیک، وسط جنگل‌های شمال 🌲',119),
      msg(103,11,1,'سلام! همین چیزی بود که لازم داشتیم 😌',116),
      msg(104,11,1,'چند روز دور از شلوغی، فقط خودمون و طبیعت.',115),
      msg(105,11,2,'دقیقاً! اینم حال‌وهوای جایی که پیدا کردم.',110),
      msg(106,11,2,'یه گوشه‌ی آروم برای خاطره‌های تازه 🌿',109,{kind:'landscape',reactions:[{emoji:'🤍',count:1,mine:true}]}),
      msg(107,11,1,'چقدر قشنگه! من که پایه‌ام. پنجشنبه راه بیفتیم؟',106),
      msg(108,11,2,'عالیه! قهوه هم با من ☕',2),
    ],
    12:[msg(201,12,3,'بچه‌ها نسخه‌ی جدید آماده شد. نظرتون چیه؟',55),msg(202,12,1,'ترکیب رنگ‌ها خیلی بهتر شده. دمتون گرم 👏',45),msg(203,12,4,'فایل‌های نهایی رو هم اینجا می‌فرستم.',18)],
    13:[msg(301,13,4,'یه قدم کوچیک، یه حال خوب بزرگ 🌱',200),msg(302,13,4,'برای دورهمی بعدی کجا بریم؟',30,{kind:'poll',poll:{question:'برای دورهمی بعدی کجا بریم؟',options:['کافه‌ی همیشگی ☕','یه پیاده‌روی طولانی 🌳','گالری‌گردی 🎨'],counts:[8,14,5],choice:-1,closed:false}})],
    14:[msg(401,14,3,'مرسی که خبر دادی، می‌بینمت 🙌',45)],
    15:[msg(501,15,4,'این کتاب رو حتماً بخون. فکر کنم دوستش داشته باشی 📖',82)],
    16:[msg(601,16,5,'پس جمعه، همون ساعت همیشگی ✌️',200)],
    17:[msg(701,17,6,'عکس‌ها رو دیدی؟ خیلی خوب شدن!',1440)],
  };
  const chats:Chat[] = [
    {id:11,title:users[0].name,kind:'direct',visibility:'private',owner_id:1,peer_online:true,pinned:true,can_post:true,tone:0,bio:users[0].bio},
    {id:12,title:'تیم طراحی',kind:'group',visibility:'private',owner_id:1,pinned:true,member_count:8,unread_count:3,can_post:true,tone:2,bio:'اینجا ایده‌ها به تجربه‌های خوب تبدیل می‌شن. ✨'},
    {id:13,title:'روزهای خوب',kind:'channel',visibility:'public',owner_id:1,slug:'gooddays',member_count:1284,unread_count:12,badge:'blue',can_post:true,tone:3,bio:'برای قشنگ‌تر دیدنِ چیزهای ساده‌ی زندگی 🌱'},
    {id:14,title:'علی احمدی',kind:'direct',visibility:'private',owner_id:1,peer_online:true,can_post:true,tone:1},
    {id:15,title:'سارا کریمی',kind:'direct',visibility:'private',owner_id:1,can_post:true,tone:4},
    {id:16,title:'رفقای قدیمی',kind:'group',visibility:'private',owner_id:5,member_count:12,can_post:true,tone:5},
    {id:17,title:'رها نادری',kind:'direct',visibility:'private',owner_id:1,can_post:true,tone:6},
  ].map(c=>({...c,last_message:messages[c.id]?.at(-1)}));
  const captions=['گاهی فقط باید مکث کرد. 🌿','قهوه، کتاب و یک عصر آرام ☕','کمتر، اما بهتر.','از مسیر لذت ببر ✨'];
  return {chats,messages,contacts:users,user:demoUser,drafts:{},stories:users.slice(0,4).map((author,i)=>({id:i+1,user_id:author.id,author,kind:i===0?'landscape':'text',caption:captions[i],audience:'public',created_at:ago(i*25+10),expires_at:new Date(Date.now()+20*3600000).toISOString()}))};
}
