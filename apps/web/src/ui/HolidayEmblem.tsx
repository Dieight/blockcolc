import { t, useI18n } from '../i18n';
import { useEffect, useId, useRef, useState, type CSSProperties } from 'react';
import { createPortal } from 'react-dom';
import { birthdayOnDate, holidayEmblemsOnDate, type BirthdaySettings } from '@blockcolc/domain';
import { useBackLayer } from '../back-layer';
import {PixelClose} from './PixelIcon';

// Original, integer-grid sprites. No emoji font or downloaded festival artwork.
const SPRITES:Record<string,string[]>={
 cake:['..b..b..b..','..c..c..c..','..c..c..c..','.ccccccccc.','.cacacacac.','.ccccccccc.','.bbbbbbbbb.','.aaaaaaaaa.','.ccccccccc.','.bbbbbbbbb.','aaaaaaaaaaa'],
 star:['.....a.....','....aba....','....aba....','aaaaabaaaaa','.aabaaaaac.','..aaaaaac..','...aaaac...','..aaa.aaa..','..aa...aa..','.ac.....ca.'],
 fire:['.....a.....','.b...a...b.','..b..a..b..','...a.c.a...','....ccc....','aaacccccaaa','....ccc....','...a.c.a...','..b..a..b..','.b...a...b.','.....a.....'],
 gift:['..bb...bb..','.b..b.b..b.','..bbbbbbb..','.aaaabaaaa.','.aaaabaaaa.','..cccbccc..','..aaabaaa..','..bbbbbbb..','..aaabaaa..','..aaabaaa..','..cccbccc..'],
 lantern:['.....b.....','...bbbbb...','..caaaaac..','.aabaaabaa.','.aabaaabaa.','.aabaaabaa.','.aabaaabaa.','..caaaaac..','...bbbbb...','....bbb....','.....b.....'],
 knot:['....aba....','...a...a...','....aaa....','..aaabaaa..','.aabaaabaa.','aaabaaabaaa','.aabaaabaa.','..aaabaaa..','....bbb....','...a.b.a...','..a..b..a..'],
 cracker:['.....b.....','....b.b....','.....c.....','...bbbbb...','...aaaaa...','...ababa...','...aaaaa...','...bbbbb...','...aaaaa...','...ababa...','...bbbbb...'],
 heart:['.aaa...aaa.','aabaa.aaaaa','abaaaaaaaaa','abaaaaaaaaa','.aaaaaaaaac','..aaaaaaac.','...aaaaac..','....aaac...','.....ac....'],
 flower:['....aaa....','..aababaa..','.aabbbbbaa.','.aabbbbbaa.','..aababaa..','....aaa....','.....c.....','..cc.c.cc..','...ccccc...','.....c.....','.....c.....'],
 mail:['aaaaaaaaaaa','acaaaaaaaca','aacaaaaacaa','aaacaaacaaa','aaaabbbaaaa','aaacbbbcaaa','aacaaaaacaa','acaaaaaaaca','aaaaaaaaaaa'],
 rice:['....aaa....','.aa.aba.aa.','abaa.a.abaa','aaaaaaaaaaa','ccccccccccc','.ccccccccc.','..ccccccc..','...ccccc...','..ccccccc..'],
 book:['.bbbb.bbbb.','abbbb.bbbba','abbbb.bbbba','abbbbcbbbba','abbbbcbbbba','abbbbcbbbba','abbbbcbbbba','aaaaacaaaaa','.ccccbcccc.'],
 sprout:['.aaa...aaa.','aaaa...aaaa','.aaac.caaa.','..aaacaaa..','.....c.....','.....c.....','.....c.....','...bbbbb...','..bbbbbbb..','.bbbbbbbbb.'],
 apple:['.....c.....','.....ccc...','..aaa.aaa..','.abaaaaaaa.','.abaaaaaaa.','.aaaaaaaaa.','.aaaaaaaaa.','..aaaaaaa..','..aaa.aaa..'],
 mirror:['..ccccccc..','.caaaaaaac.','caaaabaaaac','caaabaaabac','caabaaabaac','cabaaabaaac','caaaabaaaac','.caaaaaaac.','..ccccccc..','.....c.....','..ccccccc..'],
 water:['.....a.....','....aaa....','...aaaaa...','..aabaaaa..','..abaaaaa..','.abaaaaaac.','.abaaaaaac.','.aaaaaaaaa.','..aaaaaaac.','...ccccc...'],
 bowl:['..b..b..b..','...bbbbb...','.bbbbbbbbb.','aaaaaaaaaaa','.aaaaaaaaa.','.accccccca.','..aaaaaaa..','...ccccc...','..ccccccc..'],
 hammer:['..bbbbbb...','.aaaaaaaaa.','.aaaaaa..aa','....ccc....','....ccc....','....ccc....','....ccc....','....ccc....','....ccc....','....ccc....'],
 gear:['....aaa....','.aa.aaa.aa.','.aabbbbbba.','..abaaaba..','aaabcccbaaa','aaabcccbaaa','aaabcccbaaa','..abaaaba..','.aabbbbbba.','.aa.aaa.aa.','....aaa....'],
 africa:['..aaaaa....','.aaaaaaa...','aaaaaaaaa..','.aaaaaaaaa.','..aaaaaaaa.','...aaaaaa..','....aaaaa..','....aaaa.a.','.....aaa.a.','.....aa....'],
 leaf:['......aaaa.','....aaaaaa.','...aaabaaa.','..aaabaaa..','.aaabaaa...','.aabaaa....','..aaaa.....','...c.......','..c........'],
 wind:['..aaa......','..aaa..bb..','..aaa.bbb..','..aaabbbb..','..ccccbb...','.ccccaaaa..','..cccaaaa..','.....aaaa..','.....c.....','.....c.....','.....c.....'],
 blocks:['...aaaaa...','...abbba...','...aaaaa...','...aaaaa...','bbbbb.ccccc','bbabb.ccacc','bbbbb.ccccc','bbbbb.ccccc'],
 balloon:['...aaaaa...','..abaaaaa..','.abaaaaaaa.','.abaaaaaaa.','.aaaaaaaaa.','..aaaaaaa..','...aaaaa...','....aaa....','.....c.....','....c......','.....c.....'],
 parcel:['.....a.....','....aaa....','...aaaaa...','..aababaa..','.aaabbbaaa.','.ccccccccc.','aaaaaaaaaaa','.aaaaaaaaa.','..ccccccc..'],
 boat:['........aa.','........aba','..b.b.b.aa.','aaaaaaaaaaa','.abbbbbbba.','..aaaaaaa..','c.cc.c.cc.c','ccccccccccc'],
 flag:['ccccccccccc','aaa.ccc.bbb','aaa.ccc.bbb','aaa.ccc.bbb','.a...c...b.','.....c.....','.....c.....'],
 redflag:['caaaaaaaaaa','cabbaaaaaaa','cabaaaaaaaa','caaaaaaaaaa','caaaaaaaaaa','c..........','c..........','c..........','c..........'],
 stripes:['ccccaaaaaaa','cbcbbaaaaaa','ccccaaaaaaa','bbbbbbbbbbb','aaaaaaaaaaa','bbbbbbbbbbb','aaaaaaaaaaa','c..........','c..........'],
 mooncake:['...ccccc...','.ccaaaaacc.','.caabbbbac.','caabaaabaac','caabababaac','caabaaabaac','.caabbbbac.','.ccaaaaacc.','...ccccc...'],
 rabbit:['..aa...aa..','..ab...ba..','..ab...ba..','..aa...aa..','..aaaaaaa..','.aabaaabaa.','.aaaaaaaaa.','..aaaaaaa..','...ccccc...'],
 pretzel:['..aaa.aaa..','.aabaaabaa.','aa..aba..aa','aa.aa.aa.aa','.aaabbbbaa.','..aa...aa..','...aaaaa...'],
 mug:['.bbbbbbb...','bbbbbbbbb..','aaaaaaaa.cc','aabaaaaa..c','aabaaaaa..c','aabaaaaa..c','aaaaaaaa.cc','aaaaaaaaa..','.ccccccc...'],
 pumpkin:['.....c.....','....ccc....','..aaaaaaa..','.aabaaabaa.','aaabaaabaaa','aaaaaaaaaaa','aabbbbbbbaa','aaabababaaa','.aaaaaaaaa.','..aaaaaaa..'],
 candy:['aa.......aa','aaa.aaa.aaa','.aabbbbbaa.','.aabbbbbaa.','.aabbbbbaa.','aaa.aaa.aaa','aa.......aa'],
 bat:['a.........a','aa.......aa','aaa.aaa.aaa','aaabaaabaaa','aaaaaaaaaaa','..aaaaaaa..','...aaaaa...','....aaa....'],
 paper:['aaaaaaaaaaa','aabaaaaabaa','aaabaaabaaa','aaaabbbaaaa','aaabcccbaaa','aabaaaaabaa','aa.aa.aa.aa'],
 candle:['.....a.....','....aba....','....aba....','.....a.....','....bbb....','....bbb....','....bbb....','....bbb....','....bbb....','..ccccccc..','...ccccc...'],
 tree:['.....b.....','....aaa....','...aabaa...','..aaaaaaa..','...aaaaa...','..abaaaba..','.aaaaaaaaa.','..aaaaaaa..','.aaaabaaaa.','aaaaaaaaaaa','....ccc....'],
 bell:['....ccc....','.....c.....','....aaa....','...abaaa...','..abaaaaa..','..abaaaaa..','.abaaaaaaa.','.aaaaaaaaa.','aaaaaaaaaaa','ccccccccccc','....cbc....'],
 umbrella:['....aaa....','..aabbbaa..','.aabcccbaa.','aabbcccbbaa','.....c.....','.....c.....','.....c.....','.....c.....','...c.c.....','....cc.....'],
 drum:['..bbbbbbb..','.baaaaaaab.','..ccccccc..','..cacacac..','..ccacacc..','..ccccccc..','..bbbbbbb..'],
};
const SYMBOLS:Record<string,[string,string,string,string]>={
 '生日蛋糕':['cake','#d46652','#f4c956','#f6ead6'],
 '烟花':['fire','#f4b83a','#e65a47','#fff1c2'],'礼盒':['gift','#d94c42','#f4cd56','#9a2f2a'],'星星':['star','#edc64c','#fff2c6','#d68934'],
 '灯笼':['lantern','#dc4e41','#f4c556','#962c24'],'结绳':['knot','#d9493f','#f4c254','#942a24'],'爆竹':['cracker','#de4d40','#f4c852','#5e7655'],
 '心形':['heart','#dd586e','#ffc2c8','#a6334a'],'玫瑰':['flower','#d9566b','#f2a293','#508264'],'信封':['mail','#f2e6d0','#d95a69','#b89c80'],
 '汤圆':['rice','#f5ecdc','#ffffff','#a97d60'],'含羞草':['flower','#f0ca47','#f8e37d','#5e8d5e'],'书':['book','#c98a55','#f3f0e2','#8a5c38'],
 '嫩芽':['sprout','#6ba252','#9d7553','#426c48'],'苹果':['apple','#db5346','#f7a66e','#4e7e4b'],'镜子':['mirror','#8cc4d4','#e6f5f7','#c19956'],
 '水滴':['water','#56b4d3','#d2f1f7','#3c7e9b'],'花碗':['bowl','#c9d9d6','#e8748a','#79aaa6'],'锤子':['hammer','#b4c0bb','#eef3e4','#a57a52'],
 '齿轮':['gear','#c59a58','#ebd08b','#736a5b'],'非洲轮廓':['africa','#ddb256','#6e9c5e','#e67e46'],'绿叶':['leaf','#73a259','#a8c977','#4a7042'],
 '风车':['wind','#e26d5c','#f0cc62','#6789b8'],'积木':['blocks','#f0bc52','#de7268','#6899b5'],'气球':['balloon','#e67285','#ffc2c6','#887e78'],
 '粽子':['parcel','#69985c','#a6be76','#c9a266'],'龙舟':['boat','#ae8250','#6d9d5c','#67b6c2'],'三色旗串':['flag','#5c8fb8','#e25856','#f4f0e0'],
 '红旗':['redflag','#de4c44','#f4cf52','#967a5c'],'星条旗':['stripes','#de5e55','#f3eee0','#4f76b5'],
 '月饼':['mooncake','#d59e54','#8b633d','#f5d38e'],'桂花':['flower','#edc952','#f8dfa0','#709568'],'玉兔':['rabbit','#f2e8d5','#de7b84','#c7b29c'],
 '椒盐卷饼':['pretzel','#c98e4c','#f0d49c','#7a5738'],'啤酒花':['flower','#93aa63','#c5c88a','#5a805e'],'杯':['mug','#e2b544','#f7f0d6','#98b3b8'],
 '南瓜灯':['pumpkin','#e68a3e','#ffe17a','#5e7e4c'],'糖果':['candy','#de6e8d','#f6d77e','#88aeb8'],'蝙蝠':['bat','#7d6b99','#f0c975','#514169'],
 '万寿菊':['flower','#e7a14b','#f4c064','#6a945d'],'剪纸彩旗':['paper','#e87e92','#74b8bc','#f0c55e'],'烛光':['candle','#f4c54c','#fff3cb','#b08154'],
 '常青树':['tree','#3d7850','#f2c94c','#8b5a3c'],'铃铛':['bell','#e2b44b','#fff1bd','#9c7129'],'彩色小伞':['umbrella','#e07288','#ecc65a','#679bb8'],'鼓':['drum','#c28162','#eee0b8','#727a6f'],
};
export function HolidayPixelGlyph({emblem}:{emblem:string}){
  useI18n();
 const [sprite,a,b,c]=SYMBOLS[emblem]!;const rows=SPRITES[sprite]!;
 return <svg viewBox="0 0 12 12" className="holiday-pixel" aria-hidden="true" shapeRendering="crispEdges">{rows.flatMap((row,y)=>[...row].flatMap((cell,x)=>cell==='.'?[]:<rect key={`${x}:${y}`} x={x+(12-row.length)/2} y={y+(12-rows.length)/2} width="1" height="1" fill={{a,b,c}[cell as 'a'|'b'|'c']}/>))}</svg>;
}

export function HolidayEmblem({date,slot,birthday}:{date:string;slot:0|1|2;birthday?:BirthdaySettings}){
  useI18n();
 const holiday=holidayEmblemsOnDate(date)[slot];
 const cake=slot===0&&birthday&&birthdayOnDate(birthday,date)
  ?{emblem:'生日蛋糕',holiday:{id:'birthday',name:'生日快乐',description:'今天属于你。小蛋糕留在聚落，祝你新的一岁自在生长。'}}:null;
 if(holiday&&cake)return <span className="holiday-emblem-group"><OccasionEmblem entry={holiday} date={date}/><OccasionEmblem entry={cake} date={date}/></span>;
 const entry=holiday??cake;
 return entry?<OccasionEmblem entry={entry} date={date}/>:null;
}
function OccasionEmblem({date,entry}:{date:string;entry:{emblem:string;holiday:{id:string;name:string;description:string}}}){
 useI18n();
 const [open,setOpen]=useState(false);
 const button=useRef<HTMLButtonElement>(null),popover=useRef<HTMLDivElement>(null);const id=useId();
 const [position,setPosition]=useState<CSSProperties>({});
 const close=()=>{setOpen(false);button.current?.focus({preventScroll:true});};
 useBackLayer(open,()=>{close();return true;});
 useEffect(()=>setOpen(false),[date,entry.holiday.id]);
 useEffect(()=>{
  if(!open)return;
  const rect=button.current!.getBoundingClientRect(),width=Math.min(290,innerWidth-24);
  setPosition({width,left:Math.max(12,Math.min(innerWidth-width-12,rect.right-width)),top:rect.bottom+120>innerHeight?Math.max(12,rect.top-112):rect.bottom+8});
  const outside=(e:Event)=>{if(!button.current?.contains(e.target as Node)&&!popover.current?.contains(e.target as Node))setOpen(false);};
  const key=(e:KeyboardEvent)=>{if(e.key==='Escape'){e.preventDefault();e.stopImmediatePropagation();close();}};
  document.addEventListener('pointerdown',outside,true);document.addEventListener('focusin',outside);window.addEventListener('keydown',key,true);
  return()=>{document.removeEventListener('pointerdown',outside,true);document.removeEventListener('focusin',outside);window.removeEventListener('keydown',key,true);};
 },[open]);
 return <span className="holiday-emblem" data-holiday={entry.holiday.id} onPointerDown={e=>e.stopPropagation()} onPointerUp={e=>e.stopPropagation()}>
  <button ref={button} type="button" className="holiday-emblem-button" aria-label={`${t(entry.holiday.name)} · ${t(entry.emblem)}`} aria-expanded={open} aria-controls={open?id:undefined} onClick={()=>setOpen(v=>!v)}><HolidayPixelGlyph emblem={entry.emblem}/></button>
  {open&&createPortal(<div ref={popover} id={id} className="holiday-intro" role="dialog" aria-label={t("{0}介绍", t(entry.holiday.name))} style={position}><div><strong>{t(entry.holiday.name)}</strong><button type="button" aria-label={t("关闭节日介绍")} onClick={close}><PixelClose size={16}/></button></div><p>{t(entry.holiday.description)}</p></div>,document.body)}
 </span>;
}
