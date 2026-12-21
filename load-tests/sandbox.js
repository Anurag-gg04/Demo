import http from 'k6/http';
import {check,sleep} from 'k6';
export const options={vus:3,duration:'20s',thresholds:{http_req_failed:['rate<0.01'],http_req_duration:['p(95)<1000'],checks:['rate==1']}};
const base=__ENV.BANK_URL||'http://host.docker.internal:8082';
export function setup(){const csrf=http.get(base+'/api/auth/csrf').json();const login=http.post(base+'/api/auth/login',JSON.stringify({email:__ENV.ADMIN_EMAIL,password:__ENV.ADMIN_PASSWORD}),{headers:{'Content-Type':'application/json',[csrf.headerName]:csrf.token}});if(login.status!==200||login.json('mfaRequired'))throw new Error('A dedicated non-MFA local test administrator is required');const cookies=http.cookieJar().cookiesForURL(base);return {cookie:cookies.SESSION[0]};}
export default function(data){http.cookieJar().set(base,'SESSION',data.cookie);for(const path of ['/api/admin/dashboard','/api/admin/users?size=12','/api/admin/transactions?size=12','/api/admin/system-health']){const r=http.get(base+path);check(r,{'authenticated response':r.status===200});}sleep(.3);}
